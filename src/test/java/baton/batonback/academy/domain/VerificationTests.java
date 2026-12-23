package baton.batonback.academy.domain;

import baton.batonback.shared.BusinessException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static baton.batonback.academy.domain.ReviewStatus.APPROVED;
import static baton.batonback.academy.domain.ReviewStatus.NOT_SUBMITTED;
import static baton.batonback.academy.domain.ReviewStatus.PENDING;
import static baton.batonback.academy.domain.ReviewStatus.REJECTED;
import static baton.batonback.academy.domain.ReviewStatus.SUPPLEMENT_REQUESTED;
import static baton.batonback.academy.domain.VerificationType.INITIAL;
import static baton.batonback.academy.domain.VerificationType.REAPPLICATION;
import static baton.batonback.academy.domain.VerificationType.REVERIFICATION;

/** 검수 묶음의 유형과 회차가 심사 결과와 독립적으로 보존되는지 검사한다. */
class VerificationTests {

    private final Instant now = Instant.parse("2026-12-23T08:00:00Z");
    private final UUID academyId = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID operator = UUID.randomUUID();

    /** 초안을 여러 번 수정해서 정보 버전이 높아도 첫 신청은 최초 인증이다. */
    @Test
    void firstSubmissionAndRejection() {
        var first = Verification.submit(academy(NOT_SUBMITTED), null, now);
        assertFirstRound(first, INITIAL);

        var rejected = decide(first, REJECTED);
        assertThat(rejected.verificationType()).isEqualTo(INITIAL);
        var next = Verification.submit(academy(REJECTED), rejected, now.plusSeconds(2));
        assertFirstRound(next, REAPPLICATION);
        assertThat(next.rootCaseId()).isNotEqualTo(first.id());
    }

    /** 세 유형 모두 두 번 보완해도 시작 사유와 첫 회차의 ID가 유지된다. */
    @Test
    void supplementsKeepTheOriginalTypeAndRoot() {
        var first = Verification.submit(academy(NOT_SUBMITTED), null, now);
        var recheck = Verification.reverify(academy(PENDING), now);
        assertFirstRound(recheck, REVERIFICATION);
        var retry = Verification.submit(academy(REJECTED), decide(recheck, REJECTED), now.plusSeconds(2));
        assertFirstRound(retry, REAPPLICATION);

        for (var root : new Verification[]{first, recheck, retry}) {
            var round = root;
            for (int number = 2; number <= 3; number++) {
                var previous = decide(round, SUPPLEMENT_REQUESTED);
                round = Verification.submit(academy(SUPPLEMENT_REQUESTED), previous,
                        previous.reviewedAt().plusSeconds(1));
                assertThat(round.rootCaseId()).isEqualTo(root.id());
                assertThat(round.roundNo()).isEqualTo(number);
                assertThat(round.verificationType()).isEqualTo(root.verificationType());
                assertThat(round.id()).isNotEqualTo(previous.id());
            }
            assertThat(decide(round, APPROVED).verificationType()).isEqualTo(root.verificationType());
        }
    }

    /** 검수 결과가 누락되거나 현재 상태와 어긋나면 임의의 유형을 부여하지 않는다. */
    @Test
    void inconsistentHistoryCannotStartANewGroup() {
        var first = Verification.submit(academy(NOT_SUBMITTED), null, now);
        assertThatThrownBy(() -> Verification.submit(academy(REJECTED), null, now))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> Verification.submit(academy(SUPPLEMENT_REQUESTED), decide(first, REJECTED), now))
                .isInstanceOf(BusinessException.class);
    }

    /** 동일 학원의 검수 직전 상태를 구성한다. */
    private Academy academy(ReviewStatus status) {
        var data = new AcademyDetails("본원", "테스트", "4719000000", "예시로 1", "0540000000",
                "0000000000", "예시", LocalDate.of(2020, 1, 1));
        return new Academy(academyId, owner, data, status, 3, 1, 0);
    }

    /** 신청 직후 한 번의 심사를 재현한다. */
    private Verification decide(Verification review, ReviewStatus status) {
        var decision = new Verification.Decision(status, true, true, true, "결정", null);
        return review.decide(operator, 0, decision, review.submittedAt().plusSeconds(1));
    }

    /** 새 묶음은 자기 자신을 가리키는 대기 중인 1차 신청이다. */
    private void assertFirstRound(Verification review, VerificationType expected) {
        assertThat(review.verificationType()).isEqualTo(expected);
        assertThat(review.rootCaseId()).isEqualTo(review.id());
        assertThat(review.roundNo()).isOne();
        assertThat(review.status()).isEqualTo(PENDING);
    }
}
