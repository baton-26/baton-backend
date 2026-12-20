package baton.batonback.job;

import baton.batonback.job.domain.JobStatus;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 이 테스트에서만 실제 Spring 정기 실행을 켜 수동 호출 없이도 자동 중지되는지 검사한다. */
@TestPropertySource(properties = {"baton.job.auto-pause.enabled=true", "baton.job.auto-pause.delay=PT0.2S"})
class JobDeadlineSchedulerTests extends RecruitmentSupport {

    /** 정기 작업이 마감된 공고를 찾아 상태와 이력, 원장 알림을 함께 저장한다. */
    @Test
    void schedulesTheSweepWithoutManualInvocation() {
        openJob();
        expire();
        await().atMost(10, TimeUnit.SECONDS).until(() -> jobs.detail(owner, id).status() == JobStatus.PAUSED);
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "AUTO_PAUSED");
        assertThat(db.queryForObject("""
                select count(*) from notification where job_request_id=? and recipient_id=? and kind='JOB_AUTO_PAUSED'
                """, Integer.class, id, owner.id())).isOne();
    }
}
