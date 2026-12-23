package baton.batonback.account.application.command;

import baton.batonback.account.api.AccountMeasures;
import baton.batonback.account.application.port.AccountStates;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.LoginQuery;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.application.port.LoginStore.Device;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordPolicy;
import baton.batonback.platform.AccessVerifier;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 비밀번호와 현재 계정 상태를 확인하고 기기별 로그인 수명을 관리한다. */
@Service
public class LoginService implements AccessVerifier {

    private final AccountRepository accounts;
    private final LoginQuery query;
    private final PasswordEncoder encoder;
    private final AccessTokens tokens;
    private final LoginStore logins;
    private final Clock clock;
    private final String dummyHash;
    private final AccountStates states;
    private final AccountMeasures measures;

    /** 없는 주소에도 같은 비용의 해시 검사를 한 번 수행한다. */
    LoginService(AccountRepository accounts, LoginQuery query, PasswordEncoder encoder, AccessTokens tokens,
            LoginStore logins, Clock clock, AccountStates states, AccountMeasures measures) {
        this.states = states;
        this.measures = measures;
        this.accounts = accounts;
        this.query = query;
        this.encoder = encoder;
        this.tokens = tokens;
        this.logins = logins;
        this.clock = clock;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    /** 재설정과 동일한 순서로 로그인 수단을 잠그고 검증한 버전으로만 토큰을 발급한다. */
    @Transactional
    public Grant login(String address, String password, Mode mode) {
        FieldViolations violations = new FieldViolations();
        var email = violations.collect("email", () -> new EmailAddress(address));
        violations.throwIfAny();
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_BYTES) {
            throw new BusinessException(AccountErrorCode.AUTH_INVALID_CREDENTIALS);
        }
        try {
            logins.checkUnlocked(email.value());
            var account = accounts.lockByLoginEmail(email).orElse(null);
            logins.checkUnlocked(email.value());
            String hash = account == null ? dummyHash : account.identity().passwordHash().value();
            if (!encoder.matches(password, hash) || account == null) {
                logins.fail(email.value());
                throw new BusinessException(AccountErrorCode.AUTH_INVALID_CREDENTIALS);
            }
            if (!account.identity().isVerified()) {
                throw new BusinessException(AccountErrorCode.AUTH_EMAIL_UNVERIFIED);
            }
            int version = account.identity().credentialVersion();
            states.lockForIssue(account.id());
            var user = active(account.id(), version);
            var sid = UUID.randomUUID();
            var device = new Device(user.id(), version, mode,
                    clock.instant().plus(Duration.ofDays(mode.totalDays)).getEpochSecond());
            Grant grant = issue(user, sid, device);
            logins.clearFailures(email.value());
            logins.start(sid, device, TokenSecrets.digest(grant.refresh()));
            return grant;
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 토큰 원문은 요청 처리 중에만 사용하고 검증에 성공한 한 요청에만 새 값을 돌려준다. */
    @Transactional
    public Grant refresh(String token, boolean app) {
        if (token == null || !token.matches("[a-f0-9-]{36}[.][A-Za-z0-9_-]{43}")) {
            throw invalid();
        }
        UUID sid;
        try {
            sid = UUID.fromString(token.substring(0, 36));
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
        try {
            Device device = device(sid, app);
            states.lockForIssue(device.accountId());
            var user = active(device.accountId(), device.version());
            Grant next = issue(user, sid, device);
            // 서명에 실패한 경우에는 기존 토큰을 잃지 않는다. 키가 사라졌다면 아래 연산은 생성하지 않는다.
            if (!logins.rotate(sid, TokenSecrets.digest(token), TokenSecrets.digest(next.refresh()),
                    next.seconds())) {
                throw invalid();
            }
            return next;
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 서명된 기기만 로그아웃한다. 만료된 토큰으로도 그 기기를 닫을 수 있다. */
    public void logout(String access, boolean app) {
        var claims = tokens.parse(access);
        try {
            Device record = logins.find(claims.sid());
            if (record != null) {
                if (!claims.accountId().equals(record.accountId()) || (record.mode() == Mode.APP) != app) {
                    throw invalid();
                }
                logins.end(claims.sid());
            }
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 발급 시점과 다른 상태나 역할로 권한을 행사하지 못하게 한다. */
    @Override
    public CurrentUser verify(String accessToken, boolean app) {
        var claims = tokens.parse(accessToken);
        try {
            CurrentUser user = active(claims.accountId(), claims.version());
            Device device = device(claims.sid(), app);
            if (!user.role().equals(claims.role()) || !device.accountId().equals(user.id())
                    || device.version() != claims.version()) {
                throw invalid();
            }
            if (!clock.instant().isBefore(claims.expires())) {
                throw new BusinessException(AccountErrorCode.AUTH_ACCESS_EXPIRED);
            }
            return user;
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 정지 중인 계정만 추가로 만료를 확인하고 정지 해제 이후의 버전도 재검사한다. */
    private CurrentUser active(UUID id, int version) {
        var state = query.find(id);
        if (state != null && "SUSPENDED".equals(state.status()) && state.version() == version) {
            measures.resumeIfEligible(id);
            state = query.find(id);
        }
        if (state == null || state.version() != version || !state.verified()) {
            throw invalid();
        }
        if ("SUSPENDED".equals(state.status())) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_SUSPENDED);
        }
        if (!"ACTIVE".equals(state.status())) {
            throw invalid();
        }
        return new CurrentUser(id, state.role());
    }

    /** 서버에서 삭제했거나 로그인 방식이 다른 기기 기록은 사용할 수 없다. */
    private Device device(UUID sid, boolean app) {
        Device device = logins.find(sid);
        if (device == null || (device.mode() == Mode.APP) != app
                || clock.instant().getEpochSecond() >= device.deadline()) {
            throw invalid();
        }
        return device;
    }

    /** 미사용 기한을 연장하더라도 최초 로그인부터의 최대 수명은 늘리지 않는다. */
    private Grant issue(CurrentUser user, UUID sid, Device device) {
        var now = clock.instant();
        long lifetime = Math.min(Duration.ofDays(device.mode().idleDays).toSeconds(),
                device.deadline() - now.getEpochSecond());
        var claims = new AccessTokens.Claims(user.id(), user.role(), device.version(), sid,
                now.plus(Duration.ofMinutes(10)));
        return new Grant(user, tokens.issue(claims), TokenSecrets.refresh(sid), device.mode(), lifetime);
    }

    /** 일시 장애와 구분되는 재로그인 응답이다. */
    private BusinessException invalid() {
        return new BusinessException(CommonErrorCode.AUTH_LOGIN_REQUIRED);
    }

    /** 응답을 만드는 동안만 토큰을 보유한다. */
    public record Grant(CurrentUser user, String access, String refresh, Mode mode, long seconds) {

        /** 로그에는 토큰을 남기지 않는다. */
        @Override
        public String toString() {
            return "Grant[가림]";
        }
    }
}
