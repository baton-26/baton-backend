package baton.batonback.account;

import baton.batonback.DataStoreTestConfiguration;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.account.PasswordHash;
import baton.batonback.account.domain.challenge.AuthChallenge;
import baton.batonback.account.domain.challenge.AuthChallengeRepository;
import baton.batonback.account.domain.challenge.OneTimeSecret;
import baton.batonback.shared.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 회원과 인증 요청의 저장소 구현을 실제 PostgreSQL로 검사한다.
 *
 * <p>가입 처리를 거치지 않고 저장소를 직접 불러, 가입 처리의 사전 확인이 막아 주지 못하는 경우
 * (두 요청이 같은 이메일로 동시에 가입)를 일부러 만든다. 컨텍스트를 한 번만 띄우도록 지역 테스트와 같은 구성을 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(DataStoreTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class AccountPersistenceTests {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AuthChallengeRepository challenges;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /** 저장한 뒤에는 그 이메일로 가입한 회원이 있다고 답한다. 저장하지 않은 이메일은 없다고 답한다. */
    @Test
    void findsExistingLoginEmail() {
        EmailAddress email = newEmail();
        assertThat(accounts.existsByLoginEmail(email)).isFalse();

        transactions.executeWithoutResult(status -> accounts.add(newAccount(email)));

        assertThat(accounts.existsByLoginEmail(email)).isTrue();
        assertThat(accounts.existsByLoginEmail(newEmail())).isFalse();
    }

    /**
     * 사전 확인을 통과한 두 가입이 같은 이메일로 저장되려 하면, 나중 저장은 DB의 고유 제약에 막히고
     * "이미 가입된 이메일" 오류가 된다. 나중 가입의 회원 줄도 함께 취소된다.
     */
    @Test
    void turnsUniqueViolationIntoAlreadyRegistered() {
        EmailAddress email = newEmail();
        Account first = newAccount(email);
        Account second = newAccount(email);
        transactions.executeWithoutResult(status -> accounts.add(first));

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> accounts.add(second)))
                .isInstanceOfSatisfying(BusinessException.class, exception -> assertThat(exception.errorCode())
                        .isEqualTo(AccountErrorCode.ACCOUNT_EMAIL_ALREADY_REGISTERED));

        assertThat(countAccount(first.id())).isEqualTo(1);
        assertThat(countAccount(second.id())).isZero();
    }

    /** 고유 제약에 막혔을 때 DB 오류 문구에 들어 있는 이메일이 로그에 남지 않는다. */
    @Test
    void doesNotLogEmailWhenUniqueViolationHappens(CapturedOutput output) {
        EmailAddress email = newEmail();
        transactions.executeWithoutResult(status -> accounts.add(newAccount(email)));

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> accounts.add(newAccount(email))))
                .isInstanceOf(BusinessException.class);

        assertThat(output.getAll()).doesNotContain(email.value());
    }

    /** 다른 DB 제약에 막힌 저장은 "이미 가입된 이메일"로 바꾸지 않고 원래 오류 그대로 낸다. */
    @Test
    void keepsOtherConstraintViolationsAsErrors() {
        Account account = newAccount(newEmail());
        transactions.executeWithoutResult(status -> accounts.add(account));

        // 같은 회원을 한 번 더 저장하면 이메일 제약보다 회원 기본 키 제약에 먼저 걸린다.
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> accounts.add(account)))
                .isNotInstanceOf(BusinessException.class);
    }

    /** 저장한 인증 요청을 다시 읽으면 값이 그대로다. 해시와 시각도 달라지지 않는다. */
    @Test
    void restoresChallengeAsStored() {
        EmailAddress email = newEmail();
        Account account = newAccount(email);
        OneTimeSecret secret = OneTimeSecret.generate();
        AuthChallenge issued = AuthChallenge.issueEmailVerification(UUID.randomUUID(), account.id(),
                account.identity().id(), email, secret, NOW);
        transactions.executeWithoutResult(status -> {
            accounts.add(account);
            challenges.add(issued);
        });

        AuthChallenge found = challenges.findById(issued.id()).orElseThrow();

        assertThat(found).usingRecursiveComparison().isEqualTo(issued);
        assertThat(found.secretDigest()).isEqualTo(secret.digest());
        assertThat(found.isUsableAt(NOW)).isTrue();
    }

    /** 없는 인증 요청 ID로 찾으면 빈 값을 준다. */
    @Test
    void findsNothingForUnknownChallenge() {
        assertThat(challenges.findById(UUID.randomUUID())).isEmpty();
    }

    /**
     * 이메일 가입으로 만든 새 회원을 준비한다.
     *
     * @param email 로그인 이메일
     * @return 아직 저장하지 않은 회원
     */
    private static Account newAccount(EmailAddress email) {
        return Account.signUpWithEmail(UUID.randomUUID(), UUID.randomUUID(), AccountRole.OWNER, email,
                new PasswordHash("{bcrypt}test-hash"), NOW);
    }

    /**
     * 다른 테스트와 겹치지 않는 이메일을 만든다.
     *
     * @return 새 이메일
     */
    private static EmailAddress newEmail() {
        return new EmailAddress("repo-" + UUID.randomUUID() + "@example.com");
    }

    /**
     * 이 ID의 회원 줄 수를 센다.
     *
     * @param accountId 회원 ID
     * @return 0 또는 1
     */
    private int countAccount(UUID accountId) {
        return jdbc.queryForObject("SELECT count(*) FROM account WHERE id = ?", Integer.class, accountId);
    }
}
