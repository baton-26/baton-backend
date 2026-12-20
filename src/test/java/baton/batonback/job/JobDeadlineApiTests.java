package baton.batonback.job;

import baton.batonback.job.application.command.JobDeadlineSweep;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobStatus;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 마감 연장 API와 실제 자동 중지 처리의 연결, 소유권과 버전 검사를 검증한다. */
class JobDeadlineApiTests extends RecruitmentSupport {

    @Autowired private JobDeadlineSweep sweep;

    /** 연장한 뒤 원장이 다시 열어야 하며, 두 번째 마감은 새로운 이력과 알림을 만든다. */
    @Test
    void oneNotificationPerDeadlineAndExplicitResume() throws Exception {
        var token = bearer(owner.id());
        openJob();
        expire();
        sweep.run();
        sweep.run();
        var paused = jobs.detail(owner, id);
        assertThat(paused.status()).isEqualTo(JobStatus.PAUSED);
        assertThat(paused.rowVersion()).isEqualTo(2);
        assertThat(paused.conditionVersion()).isOne();
        assertThat(autoNotices()).isOne();
        mvc.perform(post(path + "/resume").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rowVersion\":2}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("JOB_CLOSES_AT_PASSED"));
        extend(token, 1, deadline).andExpect(status().isConflict());
        extend(token, 2, deadline).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAUSED"))
                .andExpect(jsonPath("$.conditionVersion").value(1)).andExpect(jsonPath("$.rowVersion").value(3));
        mvc.perform(post(path + "/resume").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rowVersion\":3}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
        expire();
        sweep.run();
        assertThat(autoNotices()).isEqualTo(2);
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "AUTO_PAUSED", "RESUMED", "AUTO_PAUSED");
        assertThat(db.queryForObject("""
                select count(*) from notification_delivery d join notification n on n.id = d.notification_id
                where n.job_request_id = ?
                """, Integer.class, id)).isZero();
    }

    /** 원장 자신의 공고에서 기존보다 늦은 마감만 받으며 이미 진행 중인 모집은 유지한다. */
    @Test
    void ownerCanOnlyExtendAnActiveOrPausedJob() throws Exception {
        String token = bearer(owner.id());
        var later = deadline.plusSeconds(120);
        extend(token, 0, later).andExpect(status().isConflict());
        openJob();
        extend(bearer(member("OWNER")), 1, later).andExpect(status().isNotFound());
        extend(bearer(member("INSTRUCTOR")), 1, later).andExpect(status().isForbidden());
        extend(token, 1, deadline).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("closesAt"));
        mvc.perform(patch(path + "/deadline").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rowVersion\":1}"))
                .andExpect(status().isBadRequest());
        extend(token, 1, later).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.rowVersion").value(2)).andExpect(jsonPath("$.conditionVersion").value(1));
        assertThat(jobs.detail(owner, id).details().closesAt()).isEqualTo(later);
        jobs.change(owner, id, 2, JobEvent.Type.CLOSED);
        extend(token, 3, later.plusSeconds(1)).andExpect(status().isConflict());
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "CLOSED");
    }

    /** 한 번의 자동 중지 이력에 대응하는 정확한 원장·공고·시각의 알림을 센다. */
    private int autoNotices() {
        return db.queryForObject("""
                select count(*) from notification n join job_event e
                    on n.job_request_id = e.job_request_id and n.created_at = e.occurred_at
                    and n.event_key = 'JOB_AUTO_PAUSED:' || e.id
                where e.job_request_id=? and e.event_type='AUTO_PAUSED' and e.actor_id is null
                    and n.kind='JOB_AUTO_PAUSED' and n.recipient_id=?
                """, Integer.class, id, owner.id());
    }

    /** 인증을 거쳐 마감 연장을 요청한다. */
    private ResultActions extend(String token, long version, Instant closesAt) throws Exception {
        return mvc.perform(patch(path + "/deadline").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rowVersion\":" + version + ",\"closesAt\":\"" + closesAt + "\"}"));
    }
}
