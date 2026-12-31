package baton.batonback.account.application.command;

import baton.batonback.account.api.AccountRestricted;
import baton.batonback.account.api.MemberErasure;
import baton.batonback.account.api.PastWithdrawals;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.AccountStates;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.PasswordPolicy;
import baton.batonback.account.domain.account.SocialIdentity;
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
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** 본인 확인 후 계정 사용을 영구 중단하고, 같은 트랜잭션에서 개인 원문과 로그인 수단을 파기한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccountWithdrawal implements PastWithdrawals {

    private final AccountRepository accounts;
    private final AccountStates states;
    private final AccessTokens tokens;
    private final LoginStore logins;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final AuditTrail audit;
    private final Clock clock;

    /** 로그인 원문 없이 커밋 후 정리할 회원과 현재 기기만 지정한다. */
    record DeviceCleanup(UUID member, UUID sid) {}

    /** 이메일 회원은 현재 비밀번호로 본인을 확인한다. 재설정과 같은 순서로 잠근다. */
    @Transactional
    public void withdraw(CurrentUser user, String access, boolean confirmed, String password) {
        if (!confirmed) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        var claims = claimsFor(user, access);
        var account = accounts.lockEmailIdentity(user.id()).orElseThrow(this::loginRequired);
        complete(user, claims, account, password);
    }

    /** 제공자와의 통신이 끝난 뒤에만 DB 잠금을 잡고, 본인 소셜 계정인지 다시 확인한다. */
    @Transactional
    public void withdrawSocial(CurrentUser user, AccessTokens.Claims claims, SocialIdentity verified) {
        var account = accounts.lockSocialMember(user.id()).orElseThrow(this::loginRequired);
        if (!account.matchesSocialIdentity(verified)) {
            throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
        }
        complete(user, claims, account, null);
    }

    /** 인증 필터가 확인한 회원과 요청 기기의 접근 토큰을 대조한다. */
    AccessTokens.Claims claimsFor(CurrentUser user, String access) {
        if (access == null) throw loginRequired();
        var claims = tokens.parse(access);
        if (!claims.accountId().equals(user.id()) || !claims.role().equals(user.role())) throw loginRequired();
        return claims;
    }

    /** 두 로그인 방식 모두 동일한 상태 검사, 종료 이벤트, 감사와 기기 정리 절차를 거친다. */
    private void complete(CurrentUser user, AccessTokens.Claims claims, Account account, String password) {
        var current = states.lock(user.id());
        if (!current.role().isSelfSignUpAllowed()) throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        if (!claims.accountId().equals(user.id()) || !claims.role().equals(user.role())
                || !current.role().name().equals(user.role()) || !account.identity().isVerified()
                || claims.version() != account.identity().credentialVersion()
                || !clock.instant().isBefore(claims.expires())) throw loginRequired();
        var next = current.withdraw();
        checkDevice(account, claims);
        if (account.identity().provider() == AuthProvider.EMAIL) {
            confirmPassword(account, password);
        }
        states.save(next, clock.instant());
        events.publishEvent(new AccountRestricted(user.id(), next.role() == AccountRole.OWNER,
                user.id(), AccountRestricted.Reason.WITHDRAWAL));
        // 원문이 필요한 기존 면접 종료와 수신자 통지를 먼저 확정한다. 사본 파기 실패도 함께 롤백한다.
        erase(user.id(), next.role(), claims.sid());
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.ACCOUNT, user.id(),
                AuditTrail.Action.WITHDRAW, AuditTrail.Purpose.ACCOUNT_MANAGEMENT, AuditTrail.Result.SUCCESS));
    }

    /** 예전 탈퇴에는 재확인할 로그인 기기가 없으며 기존 종료 기록과 감사 기록을 중복 생성하지 않는다. */
    @Override
    @Transactional
    public int erasePending() {
        if (!states.hasPendingErasure()) return 0;
        var members = states.pendingErasure();
        // 기동 후에는 정기 재시도가 없다. 잠긴 건만 남았다면 무한 대기 대신 운영자에게 알린다.
        if (members.isEmpty() && states.hasPendingErasure()) {
            throw new CannotAcquireLockException("파기 대기 중인 탈퇴 회원이 잠겨 있습니다.");
        }
        for (var id : members) {
            erase(id, states.lock(id).role(), null);
        }
        return members.size();
    }

    /** 회원 모듈과 연결된 사본을 모두 처리해야 파기 시각을 기록한다. */
    private void erase(UUID member, AccountRole role, UUID sid) {
        var at = clock.instant();
        events.publishEvent(new MemberErasure(member, role == AccountRole.OWNER, at));
        states.erase(member, at);
        events.publishEvent(new DeviceCleanup(member, sid));
    }

    /** 제공자 응답을 기다리는 중 로그아웃한 기기는 탈퇴를 완료할 수 없다. */
    private void checkDevice(Account account, AccessTokens.Claims claims) {
        try {
            var device = logins.find(claims.sid());
            if (device == null || !device.accountId().equals(account.id()) || device.version() != claims.version()
                    || device.deadline() <= clock.instant().getEpochSecond()) throw loginRequired();
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 비밀번호 확인은 기존 로그인 실패 제한을 공유한다. */
    private void confirmPassword(Account account, String password) {
        var email = account.identity().providerSubject();
        try {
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

    /** DB에서 모든 기기가 차단된 후 Redis의 다른 기기까지 정리한다. 실패해도 원문이나 기기 ID를 로그에 싣지 않는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void cleanup(DeviceCleanup device) {
        try {
            if (device.sid() != null) logins.end(device.sid());
            logins.endAll(device.member());
        } catch (DataAccessException unavailable) {
            log.warn("회원 탈퇴는 완료했지만 기기 로그인 기록을 정리하지 못했습니다. 기록은 만료 시 제거됩니다.");
        }
    }

    /** 이미 무효인 인증 정보와 다른 계정의 요청을 구분하지 않는다. */
    private BusinessException loginRequired() {
        return new BusinessException(CommonErrorCode.AUTH_LOGIN_REQUIRED);
    }
}
