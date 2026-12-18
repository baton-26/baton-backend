package baton.batonback.account.domain.terms;

import baton.batonback.account.domain.InvalidValueException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 가입할 때 받은 약관 동의의 검사 규칙을 DB 없이 검사한다.
 */
class SignUpTermsPolicyTests {

    private static final TermsSelection SERVICE = new TermsSelection("SERVICE_TERMS", "0.1");
    private static final TermsSelection PRIVACY = new TermsSelection("PRIVACY_POLICY", "0.1");
    private static final TermsSelection MARKETING = new TermsSelection("MARKETING_EMAIL", "0.1");

    /** 필수 약관은 서비스 이용약관과 개인정보 처리방침이고, 소식 이메일 수신은 선택이다. */
    @Test
    void requiredTermsAreServiceAndPrivacy() {
        assertThat(TermsType.SERVICE_TERMS.isRequired()).isTrue();
        assertThat(TermsType.PRIVACY_POLICY.isRequired()).isTrue();
        assertThat(TermsType.MARKETING_EMAIL.isRequired()).isFalse();
    }

    /** 필수 약관 둘에만 동의해도 통과한다. */
    @Test
    void acceptsRequiredTermsOnly() {
        assertThat(SignUpTermsPolicy.check(List.of(PRIVACY, SERVICE)))
                .containsExactly(TermsType.SERVICE_TERMS, TermsType.PRIVACY_POLICY);
    }

    /** 선택 약관까지 동의하면 세 종류를 모두 돌려준다. */
    @Test
    void acceptsOptionalTermsToo() {
        assertThat(SignUpTermsPolicy.check(List.of(MARKETING, SERVICE, PRIVACY)))
                .containsExactly(TermsType.SERVICE_TERMS, TermsType.PRIVACY_POLICY, TermsType.MARKETING_EMAIL);
    }

    /** 필수 약관이 하나라도 빠지면 받지 않는다. 선택 약관만 동의해도 마찬가지다. */
    @Test
    void rejectsMissingRequiredTerms() {
        assertRejected(List.of(SERVICE), "REQUIRED");
        assertRejected(List.of(PRIVACY, MARKETING), "REQUIRED");
        assertRejected(List.of(), "REQUIRED");
        assertRejected(null, "REQUIRED");
    }

    /** 서버가 지금 동의를 받는 버전과 다른 버전은 받지 않는다. 보지 않은 약관에 동의한 기록을 남기지 않는다. */
    @Test
    void rejectsOtherVersion() {
        assertRejected(List.of(SERVICE, new TermsSelection("PRIVACY_POLICY", "0.2")), "OUTDATED_VERSION");
        assertRejected(List.of(SERVICE, new TermsSelection("PRIVACY_POLICY", null)), "OUTDATED_VERSION");
    }

    /** 모르는 약관 종류와 비어 있는 항목은 받지 않는다. */
    @Test
    void rejectsUnknownType() {
        assertRejected(List.of(SERVICE, PRIVACY, new TermsSelection("LOCATION_TERMS", "0.1")), "UNKNOWN_TYPE");
        assertRejected(List.of(SERVICE, PRIVACY, new TermsSelection(null, "0.1")), "UNKNOWN_TYPE");
        assertRejected(Arrays.asList(SERVICE, PRIVACY, null), "UNKNOWN_TYPE");
    }

    /** 같은 약관을 두 번 보내면 받지 않는다. 같은 동의가 두 줄 저장되는 것을 막는다. */
    @Test
    void rejectsDuplicateTerms() {
        assertRejected(List.of(SERVICE, PRIVACY, SERVICE), "DUPLICATE");
    }

    /** 동의 기록은 그 약관의 현재 버전으로 만든다. */
    @Test
    void acceptanceRecordsCurrentVersion() {
        UUID accountId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-18T09:00:00Z");

        TermsAcceptance acceptance = TermsAcceptance.ofCurrentVersion(UUID.randomUUID(), accountId,
                TermsType.PRIVACY_POLICY, now);

        assertThat(acceptance.accountId()).isEqualTo(accountId);
        assertThat(acceptance.type()).isEqualTo(TermsType.PRIVACY_POLICY);
        assertThat(acceptance.version()).isEqualTo("0.1");
        assertThat(acceptance.agreedAt()).isEqualTo(now);
    }

    /**
     * 약관 동의 목록이 지정한 오류 코드로 거절되는지 확인한다.
     *
     * @param selections 가입자가 보낸 약관 동의 목록
     * @param code 기대하는 입력란 오류 코드
     */
    private static void assertRejected(List<TermsSelection> selections, String code) {
        assertThatThrownBy(() -> SignUpTermsPolicy.check(selections))
                .isInstanceOfSatisfying(InvalidValueException.class,
                        exception -> assertThat(exception.code()).isEqualTo(code));
    }
}
