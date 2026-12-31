package baton.batonback.account.application.command;

import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountStatus;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordPolicy;
import baton.batonback.shared.BusinessException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** 이메일 로그인에서만 비밀번호, 연속 실패 제한과 이메일 소유 확인을 검사한다. */
@Component
class EmailCredentials {

    private final AccountRepository accounts;
    private final LoginStore logins;
    private final PasswordEncoder encoder;
    private final String dummyHash;

    /** 등록되지 않은 주소도 동일한 비용으로 비밀번호를 대조한다. */
    EmailCredentials(AccountRepository accounts, LoginStore logins, PasswordEncoder encoder) {
        this.accounts = accounts;
        this.logins = logins;
        this.encoder = encoder;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    /** 비밀번호 재설정과 같은 수단을 잠그고 대기하는 동안 바뀐 실패 제한도 확인한다. */
    Account authenticate(String address, String password) {
        FieldViolations violations = new FieldViolations();
        var email = violations.collect("email", () -> new EmailAddress(address));
        violations.throwIfAny();
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_BYTES) {
            throw new BusinessException(AccountErrorCode.AUTH_INVALID_CREDENTIALS);
        }
        logins.checkUnlocked(email.value());
        var account = accounts.lockByLoginEmail(email).orElse(null);
        logins.checkUnlocked(email.value());
        // 파기 전인 과거 탈퇴 계정도 미가입과 동일한 비용·실패 횟수·오류로 처리한다.
        boolean unknown = account == null || account.status() == AccountStatus.WITHDRAWN;
        String hash = unknown ? dummyHash : account.identity().passwordHash().value();
        if (!encoder.matches(password, hash) || unknown) {
            logins.fail(email.value());
            throw new BusinessException(AccountErrorCode.AUTH_INVALID_CREDENTIALS);
        }
        if (!account.identity().isVerified()) {
            throw new BusinessException(AccountErrorCode.AUTH_EMAIL_UNVERIFIED);
        }
        return account;
    }
}
