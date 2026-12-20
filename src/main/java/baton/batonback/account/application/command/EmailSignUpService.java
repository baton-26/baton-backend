package baton.batonback.account.application.command;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordHash;
import baton.batonback.account.domain.account.PasswordPolicy;
import baton.batonback.account.domain.terms.SignUpTermsPolicy;
import baton.batonback.account.domain.terms.TermsAcceptance;
import baton.batonback.account.domain.terms.TermsAcceptanceRepository;
import baton.batonback.account.domain.terms.TermsType;
import baton.batonback.shared.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * 이메일 가입을 처리한다.
 *
 * <p>회원, 로그인 수단, 약관 동의, 이메일 인증 요청을 한 트랜잭션으로 저장한다. 하나라도 실패하면
 * 모두 취소된다. 인증 메일은 여기에서 보내지 않고 이벤트만 낸다. 메일은 한번 보내면 취소할 수 없어
 * 커밋이 끝난 뒤에 보내야 하기 때문이다.
 */
@Service
public class EmailSignUpService {

    private final AccountRepository accounts;
    private final EmailVerificationIssuer issuer;
    private final TermsAcceptanceRepository termsAcceptances;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final boolean signUpEnabled;

    /**
     * @param accounts 회원 저장소
     * @param issuer 인증 링크 발급과 커밋 뒤 메일 요청
     * @param termsAcceptances 약관 동의 기록 저장소
     * @param passwordEncoder 비밀번호를 해시로 바꾸는 도구
     * @param clock 현재 시각을 주는 시계
     * @param signUpSetting 웹과 함께 사용하는 신규 가입 허용 설정
     */
    EmailSignUpService(AccountRepository accounts, EmailVerificationIssuer issuer,
            TermsAcceptanceRepository termsAcceptances, PasswordEncoder passwordEncoder, Clock clock,
            @Value("${baton.signup.enabled:false}") String signUpSetting) {
        this.accounts = accounts;
        this.issuer = issuer;
        this.termsAcceptances = termsAcceptances;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        // Next.js와 같은 기준으로 소문자 true만 허용한다. yes, 1 등은 가입을 열지 않는다.
        this.signUpEnabled = "true".equals(signUpSetting);
    }

    /**
     * 이메일과 비밀번호로 새 회원을 만들고 이메일 인증 요청을 발급한다.
     *
     * <p>만든 회원은 이메일 미인증 상태다. 인증을 마치기 전에는 로그인할 수 없다.
     *
     * @param command 가입 요청
     * @return 새로 만든 회원의 ID
     * @throws BusinessException 신규 가입을 중단했을 때({@code ACCOUNT_SIGNUP_DISABLED}),
     *         입력값이 규칙에 맞지 않을 때({@code REQUEST_INVALID}),
     *         이미 가입된 이메일일 때({@code ACCOUNT_EMAIL_ALREADY_REGISTERED})
     */
    @Transactional
    public EmailSignUpResult signUp(EmailSignUpCommand command) {
        // 중복 검사보다 먼저 거절해야 기존 이메일도 새 이메일과 같은 응답을 받는다.
        if (!signUpEnabled) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_SIGNUP_DISABLED);
        }

        FieldViolations violations = new FieldViolations();
        EmailAddress email = violations.collect("email", () -> new EmailAddress(command.email()));
        violations.check("password", () -> PasswordPolicy.check(command.password()));
        AccountRole role = violations.collect("role", () -> AccountRole.forSignUp(command.role()));
        List<TermsType> agreedTerms = violations.collect("agreedTerms",
                () -> SignUpTermsPolicy.check(command.agreedTerms()));
        violations.throwIfAny();

        if (accounts.existsByLoginEmail(email)) {
            throw new BusinessException(AccountErrorCode.ACCOUNT_EMAIL_ALREADY_REGISTERED);
        }

        // DB의 시각 칸은 마이크로초까지 저장한다. 객체의 값과 저장된 값이 같도록 미리 맞춘다.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        PasswordHash passwordHash = new PasswordHash(passwordEncoder.encode(command.password()));
        Account account = Account.signUpWithEmail(UUID.randomUUID(), UUID.randomUUID(), role, email,
                passwordHash, now);
        accounts.add(account);

        termsAcceptances.addAll(agreedTerms.stream()
                .map(type -> TermsAcceptance.ofCurrentVersion(UUID.randomUUID(), account.id(), type, now))
                .toList());

        issuer.issue(account, now);
        return new EmailSignUpResult(account.id());
    }
}
