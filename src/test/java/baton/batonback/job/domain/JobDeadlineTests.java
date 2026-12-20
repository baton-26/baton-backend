package baton.batonback.job.domain;

import baton.batonback.job.JobFixtures;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 시계의 초 경계와 상관없이 저장 정밀도와 마감 전후를 검사한다. */
class JobDeadlineTests {

    private static final Instant DEADLINE = Instant.parse("2027-01-04T13:00:00Z");

    /** 마감 시각에 도달하는 순간부터 서버가 처리한 이력을 만들 수 있다. */
    @Test
    void automaticPauseIncludesExactDeadline() {
        var job = new JobDeadline(UUID.randomUUID(), UUID.randomUUID(), DEADLINE, 4, 10);
        assertThat(job.autoPause(DEADLINE.minusNanos(1_000))).isEmpty();
        var event = job.autoPause(DEADLINE).orElseThrow();
        assertThat(event.jobRequestId()).isEqualTo(job.id());
        assertThat(event.conditionVersion()).isEqualTo(4);
        assertThat(event.type()).isEqualTo(JobEvent.Type.AUTO_PAUSED);
        assertThat(event.actorId()).isNull();
        assertThat(event.occurredAt()).isEqualTo(DEADLINE);
    }

    /** 저장 정밀도에서 같은 마감이거나 기존 마감보다 이른 시각이면 연장이 아니다. */
    @Test
    void checksBothCurrentTimeAndStoredDeadline() {
        var job = fixedStart(JobStatus.OPEN);
        assertThatThrownBy(() -> job.extendDeadline(3, DEADLINE.plusNanos(999), DEADLINE.minusSeconds(10)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> job.extendDeadline(3, DEADLINE.minusSeconds(2), DEADLINE.minusSeconds(10)))
                .isInstanceOf(BusinessException.class);
        var now = DEADLINE.plusSeconds(5);
        assertThatThrownBy(() -> job.extendDeadline(3, now, now)).isInstanceOf(BusinessException.class);
    }

    /** 근무 시작일 당일의 마지막 마이크로초까지만 허용하고 추천 조건은 그대로 둔다. */
    @Test
    void checksKoreanStartDateAndPreservesPause() {
        var current = fixedStart(JobStatus.PAUSED);
        Instant midnight = Instant.parse("2027-01-04T15:00:00Z");
        var next = current.extendDeadline(3, midnight.minusNanos(1), DEADLINE);
        assertThat(next.details().closesAt()).isEqualTo(midnight.minusNanos(1_000));
        assertThat(next.status()).isEqualTo(JobStatus.PAUSED);
        assertThat(next.conditionVersion()).isEqualTo(current.conditionVersion());
        assertThat(next.conditionChangedAt()).isEqualTo(current.conditionChangedAt());
        assertThatThrownBy(() -> current.extendDeadline(3, midnight, DEADLINE))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.violations().getFirst().field()).isEqualTo("closesAt"));
    }

    /** 시작일이 협의 가능해도 단기 근무 기간을 넘겨서 모집할 수 없다. */
    @Test
    void enforcesShortTermEndDateWhenStartIsFlexible() {
        var conditions = new JobConditions(null, null, null, null, null, null, "SHORT", null,
                true, LocalDate.of(2027, 1, 4), null, null, null, null, null, null);
        var details = new JobDetails(null, null, DEADLINE, false, null, null, conditions);
        assertThatThrownBy(() -> details.extendDeadline(Instant.parse("2027-01-04T15:00:00Z"), DEADLINE))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.violations().getFirst().field()).isEqualTo("closesAt"));
    }

    /** 초안 편집과 모집 종료를 마감 연장 API로 우회할 수 없다. */
    @Test
    void rejectsDraftClosedAndStaleRequests() {
        for (var status : new JobStatus[] {JobStatus.DRAFT, JobStatus.CLOSED}) {
            assertThatThrownBy(() -> fixedStart(status).extendDeadline(3, DEADLINE.plusSeconds(1), DEADLINE))
                    .isInstanceOfSatisfying(BusinessException.class, ex ->
                            assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
        }
        assertThatThrownBy(() -> fixedStart(JobStatus.OPEN).extendDeadline(2, DEADLINE.plusSeconds(1), DEADLINE))
                .isInstanceOf(BusinessException.class);
    }

    /** 근무 시작일이 고정된 공고다. */
    private JobRequest fixedStart(JobStatus status) {
        return new JobRequest(UUID.randomUUID(), UUID.randomUUID(), 101, status,
                JobFixtures.complete(DEADLINE, LocalDate.of(2027, 1, 4)), 2, DEADLINE.minusSeconds(3600),
                3, DEADLINE.minusSeconds(60));
    }
}
