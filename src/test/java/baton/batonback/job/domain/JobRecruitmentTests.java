package baton.batonback.job.domain;

import baton.batonback.job.JobFixtures;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static baton.batonback.job.domain.JobEvent.Type;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 웹이나 DB 없이 모집 상태별 허용 동작과 마감 경계를 검증한다. */
class JobRecruitmentTests {

    private static final Instant DEADLINE = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant BEFORE = DEADLINE.minusNanos(1_000);

    /** 종료 상태는 최종이고 시작과 재개는 서로 바꿔 쓸 수 없다. */
    @ParameterizedTest
    @CsvSource({"DRAFT,RESUMED", "DRAFT,PAUSED", "DRAFT,CLOSED", "DRAFT,BOARD_ON",
            "PAUSED,OPENED", "CLOSED,OPENED", "CLOSED,RESUMED", "CLOSED,PAUSED", "CLOSED,BOARD_ON"})
    void rejectsWrongTransition(JobStatus status, Type event) {
        assertThatThrownBy(() -> change(job(status), event, BEFORE))
                .isInstanceOfSatisfying(BusinessException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(CommonErrorCode.STATE_CONFLICT));
    }

    /** 정기 작업의 실행 시각과 관계없이 마감 시각과 그 이후에는 시작과 재개가 불가능하다. */
    @ParameterizedTest
    @CsvSource({"DRAFT,OPENED", "PAUSED,RESUMED"})
    void deadlineIsExclusive(JobStatus status, Type event) {
        var previous = job(status);
        var opened = change(previous, event, BEFORE);
        assertThat(opened.status()).isEqualTo(JobStatus.OPEN);
        assertThat(opened.conditionVersion()).isEqualTo(previous.conditionVersion());
        assertThat(opened.conditionChangedAt()).isEqualTo(previous.conditionChangedAt());
        assertThat(opened.details()).isEqualTo(previous.details());
        for (var now : new Instant[] {DEADLINE, DEADLINE.plusSeconds(1)}) {
            assertThatThrownBy(() -> change(previous, event, now))
                    .isInstanceOfSatisfying(BusinessException.class, error -> {
                        assertThat(error.errorCode()).isEqualTo(JobErrorCode.JOB_CLOSES_AT_PASSED);
                        assertThat(error.violations().getFirst().field()).isEqualTo("details.closesAt");
                    });
        }
    }

    /** 재검수나 지역 변경 이후에는 신규 모집을 막아도 중지와 종료는 가능하다. */
    @Test
    void stoppingDoesNotRequireApprovalOrCurrentRegion() {
        var paused = job(JobStatus.OPEN).change(Type.PAUSED, 9, DEADLINE, false, value -> true, id -> false);
        var closed = paused.change(Type.CLOSED, 9, DEADLINE, false, value -> true, id -> false);
        assertThat(closed.status()).isEqualTo(JobStatus.CLOSED);
        assertThat(change(closed, Type.CLOSED, DEADLINE)).isSameAs(closed);
        assertThatThrownBy(() -> paused.change(Type.RESUMED, 9, BEFORE, true, value -> false, id -> false))
                .isInstanceOfSatisfying(BusinessException.class, failure ->
                        assertThat(failure.violations().getFirst().field()).isEqualTo("details.conditions.workRegionId"));
    }

    /** 행 버전과 추천 조건 버전을 구분할 수 있게 서로 다른 값으로 둔다. */
    private JobRequest job(JobStatus status) {
        return new JobRequest(UUID.randomUUID(), UUID.randomUUID(), 100, status, JobFixtures.complete(DEADLINE),
                3, BEFORE.minusSeconds(100), 9, BEFORE.minusSeconds(10));
    }

    /** 인증과 지역 검증을 통과하는 원장의 상태 전환이다. */
    private JobRequest change(JobRequest current, Type event, Instant now) {
        return current.change(event, current.rowVersion(), now, true, value -> false, id -> true);
    }
}
