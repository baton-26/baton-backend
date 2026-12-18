package baton.batonback.account.application.command;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordHash;
import baton.batonback.account.domain.account.PasswordPolicy;
import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.account.domain.challenge.EmailVerificationIssued;
import baton.batonback.account.domain.challenge.OneTimeSecret;
import baton.batonback.account.domain.terms.SignUpTermsPolicy;
import baton.batonback.account.domain.terms.TermsAcceptance;
import baton.batonback.account.domain.terms.TermsAcceptanceRepository;
import baton.batonback.account.domain.terms.TermsType;
import baton.batonback.shared.BusinessException;
import org.springframework.context.ApplicationEventPublisher;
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
    private final AuthChallengeRepository challenges;
    private final TermsAcceptanceRepository termsAcceptances;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /**
     * @param accounts 회원 저장소
     * @param challenges 일회성 인증 요청 저장소
     * @param termsAcceptances 약관 동의 기록 저장소
     * @param passwordEncoder 비밀번호를 해시로 바꾸는 도구
     * @param events 커밋 뒤 작업을 알리는 이벤트 발행 창구
     * @param clock 현재 시각을 주는 시계
     */
    public EmailSignUpService(AccountRepository accounts, AuthChallengeRepository challenges,
            TermsAcceptanceRepository termsAcceptances, PasswordEncoder passwordEncoder,
            ApplicationEventPublisher events, Clock clock) {
        this.accounts = accounts;
        this.challenges = challenges;
        this.termsAcceptances = termsAcceptances;
        this.passwordEncoder = passwordEncoder;
        this.events = events;
        this.clock = clock;
    }

    /**
     * 이메일과 비밀번호로 새 회원을 만들고 이메일 인증 요청을 발급한다.
     *
     * <p>만든 회원은 이메일 미인증 상태다. 인증을 마치기 전에는 로그인할 수 없다.
     *
     * @param command 가입 요청
     * @return 새로 만든 회원의 ID
     * @throws BusinessException 입력값이 규칙에 맞지 않을 때({@code REQUEST_INVALID}),
     *         이미 가입된 이메일일 때({@code ACCOUNT_EMAIL_ALREADY_REGISTERED})
     */
    @Transactional
    public EmailSignUpResult signUp(EmailSignUpCommand command) {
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

        OneTimeSecret secret = OneTimeSecret.generate();
        AuthChallenge challenge = AuthChallenge.issueEmailVerification(UUID.randomUUID(), account.id(),
                account.identity().id(), email, secret, now);
        challenges.add(challenge);

        // 토큰 원문은 저장하지 않으므로 이벤트로 넘긴다. 받는 쪽은 커밋이 끝난 뒤에 실행된다.
        events.publishEvent(new EmailVerificationIssued(challenge.id(), secret));
        return new EmailSignUpResult(account.id());
    }
}
