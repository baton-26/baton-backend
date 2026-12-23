package baton.batonback.account.application.command;

import baton.batonback.account.api.AccountRestricted;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.AccountStates;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.PasswordPolicy;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 본인 확인 후 계정 사용을 영구 중단하고, 기록 파기는 별도 절차에 맡긴다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountWithdrawal {

    private final AccountRepository accounts;
    private final AccountStates states;
    private final AccessTokens tokens;
    private final LoginStore logins;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final AuditTrail audit;
    private final Clock clock;

    /** 삭제할 기기의 번호만 커밋 이후까지 전달한다. */
    record DeviceCleanup(UUID sid) {}

    /** 탈퇴자의 식별자는 본문에서 받지 않는다. 비밀번호 재설정과 같은 순서로 잠근다. */
    @Transactional
    public void withdraw(CurrentUser user, String access, boolean confirmed, String password) {
        if (!confirmed) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        var claims = tokens.parse(access);
        if (!claims.accountId().equals(user.id()) || !claims.role().equals(user.role())) throw loginRequired();
        var account = accounts.lockEmailIdentity(user.id()).orElseThrow(this::loginRequired);
        var current = states.lock(user.id());
        if (!current.role().isSelfSignUpAllowed()) throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        if (!current.role().name().equals(user.role()) || !account.identity().isVerified()
                || claims.version() != account.identity().credentialVersion()
                || !clock.instant().isBefore(claims.expires())) throw loginRequired();
        var next = current.withdraw();
        confirmIdentity(account, claims, password);
        states.save(next, clock.instant());
        events.publishEvent(new AccountRestricted(user.id(), next.role() == AccountRole.OWNER,
                user.id(), AccountRestricted.Reason.WITHDRAWAL));
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.ACCOUNT, user.id(),
                AuditTrail.Action.WITHDRAW, AuditTrail.Purpose.ACCOUNT_MANAGEMENT, AuditTrail.Result.SUCCESS));
        events.publishEvent(new DeviceCleanup(claims.sid()));
    }

    /** 현재 기기와 비밀번호를 다시 검사한다. 로그인 실패 제한을 우회할 별도 경로를 만들지 않는다. */
    private void confirmIdentity(Account account, AccessTokens.Claims claims, String password) {
        var email = account.identity().providerSubject();
        try {
            var device = logins.find(claims.sid());
            if (device == null || !device.accountId().equals(account.id()) || device.version() != claims.version()
                    || device.deadline() <= clock.instant().getEpochSecond()) throw loginRequired();
            logins.checkUnlocked(email);
            if (password == null || password.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_BYTES
                    || !encoder.matches(password, account.identity().passwordHash().value())) {
                logins.fail(email);
                throw new BusinessException(AccountErrorCode.AUTH_INVALID_CREDENTIALS);
            }
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** DB에서 모든 기기가 차단된 후 현재 기기만 정리한다. 실패해도 원문이나 기기 ID를 로그에 싣지 않는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void cleanup(DeviceCleanup device) {
        try {
            logins.end(device.sid());
        } catch (DataAccessException unavailable) {
            log.warn("회원 탈퇴는 완료했지만 기기 로그인 기록을 정리하지 못했습니다. 기록은 만료 시 제거됩니다.");
        }
    }

    /** 이미 무효인 인증 정보와 다른 계정의 요청을 구분하지 않는다. */
    private BusinessException loginRequired() {
        return new BusinessException(CommonErrorCode.AUTH_LOGIN_REQUIRED);
    }
}
