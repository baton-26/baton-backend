package baton.batonback.job;

import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobStatus;
import java.sql.Timestamp;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 인증, 공고와 이력의 동시 저장, 중복 요청과 낙관적 잠금을 검증한다. */
class JobRecruitmentApiTests extends RecruitmentSupport {

    @Autowired private TransactionTemplate transactions;

    /** 초안의 번호와 조건을 보존하고 한 번의 실제 전환마다 이력 한 건만 추가한다. */
    @Test
    void managesRecruitmentAndVisibilityIndependently() throws Exception {
        var token = bearer(owner.id());
        var initial = jobs.detail(owner, id);
        act(token, "open", 0).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.publicNo").value(initial.publicNo())).andExpect(jsonPath("$.rowVersion").value(1));
        act(token, "open", 1).andExpect(status().isOk()).andExpect(jsonPath("$.rowVersion").value(1));
        act(token, "pause", 0).andExpect(status().isConflict());
        visibility(token, 1, true).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
        visibility(token, 2, true).andExpect(status().isOk()).andExpect(jsonPath("$.rowVersion").value(2));
        act(token, "pause", 2).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAUSED"))
                .andExpect(jsonPath("$.details.boardVisible").value(true));
        visibility(token, 3, false).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAUSED"));
        act(token, "resume", 4).andExpect(status().isOk()).andExpect(jsonPath("$.details.boardVisible").value(false));
        act(token, "close", 5).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.rowVersion").value(6)).andExpect(jsonPath("$.conditionVersion").value(1));
        act(token, "resume", 6).andExpect(status().isConflict());
        visibility(token, 6, true).andExpect(status().isConflict());
        var saved = jobs.detail(owner, id);
        assertThat(saved.details()).isEqualTo(initial.details());
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "BOARD_ON", "PAUSED", "BOARD_OFF", "RESUMED", "CLOSED");
        assertThat(db.queryForObject("""
                select count(*) from job_event where job_request_id=? and actor_id=? and condition_version=1
                """, Integer.class, id, owner.id())).isEqualTo(6);
        assertThat(db.queryForObject("select occurred_at from job_event where job_request_id=? and event_type='CLOSED'",
                Timestamp.class, id).toInstant()).isEqualTo(saved.updatedAt());
        assertThat(db.queryForObject("select count(*) from notification where job_request_id=?", Integer.class, id))
                .isZero();
    }

    /** 시작 전, 재개 전 모두 실제 검수 상태를 읽으며 재검수 중에도 중지와 종료는 가능하다. */
    @Test
    void checksCurrentAcademyOnOpenAndResumeOnly() throws Exception {
        var token = bearer(owner.id());
        verification("NOT_SUBMITTED");
        act(token, "open", 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_ACADEMY_NOT_APPROVED"));
        verification("APPROVED");
        db.update("update academy set name='초등미술' where id=?", academy);
        act(token, "open", 0).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("IDENTIFYING_TEXT"));
        db.update("update academy set name='별빛배움터' where id=?", academy);
        openJob();
        verification("PENDING");
        act(token, "pause", 1).andExpect(status().isOk());
        act(token, "resume", 2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_ACADEMY_NOT_APPROVED"));
        act(token, "close", 2).andExpect(status().isOk());
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "PAUSED", "CLOSED");
    }

    /** 값이 모자라면 해당 입력 경로를 모두 제공하고 마감된 초안도 시작시키지 않는다. */
    @Test
    void reportsIncompleteOrExpiredDraftWithoutHistory() throws Exception {
        var token = bearer(owner.id());
        jobs.replace(owner, id, 0, JobDetails.empty());
        act(token, "open", 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_REQUIRED_FIELDS_MISSING"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("details.conditions.slots")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("details.closesAt")));
        jobs.replace(owner, id, 1, JobFixtures.complete(deadline.minusSeconds(7200)));
        act(token, "open", 2).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("JOB_CLOSES_AT_PASSED"));
        assertThat(events()).isEmpty();
        assertThat(jobs.detail(owner, id).status()).isEqualTo(JobStatus.DRAFT);
    }

    /** 타인의 공개 공고도 원장 관리 화면에서는 존재 여부를 알 수 없다. */
    @Test
    void restrictsOwnerQueriesAndCommands() throws Exception {
        openJob();
        var token = bearer(owner.id());
        var other = bearer(member("OWNER"));
        visibility(token, 1, true).andExpect(status().isOk());
        act(other, "pause", 2).andExpect(status().isNotFound());
        visibility(other, 2, false).andExpect(status().isNotFound());
        act(bearer(member("INSTRUCTOR")), "close", 2).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", other)).andExpect(status().isNotFound());
        var url = "/api/v1/job-requests";
        mvc.perform(get(url).header("Authorization", other).param("status", "OPEN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(url).header("Authorization", token).param("status", "OPEN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].boardVisible").value(true))
                .andExpect(jsonPath("$.items[0].closesAt").exists()).andExpect(jsonPath("$.items[0].details").doesNotExist());
        mvc.perform(get(url).header("Authorization", token).param("status", "TYPO")).andExpect(status().isBadRequest());
        mvc.perform(patch(path + "/visibility").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rowVersion\":2}")).andExpect(status().isBadRequest());
        mvc.perform(post(path + "/pause").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rowVersion\":2.2}")).andExpect(status().isBadRequest());
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "BOARD_ON");
    }

    /** 이력을 실제로 넣은 뒤 취소하면 모집 상태와 이력이 모두 사라진다. */
    @Test
    void rollbackIncludesBothStateAndEvent() {
        transactions.executeWithoutResult(tx -> {
            openJob();
            assertThat(events()).containsExactly("OPENED");
            tx.setRollbackOnly();
        });
        assertThat(jobs.detail(owner, id).status()).isEqualTo(JobStatus.DRAFT);
        assertThat(events()).isEmpty();
    }

    /** 중지와 종료가 같은 버전으로 경합하면 뒤 요청은 실패하고 이력도 남지 않는다. */
    @Test
    void onlyWinningTransitionProducesHistory() throws Exception {
        openJob();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = transactions.execute(tx -> {
                jobs.change(owner, id, 1, JobEvent.Type.PAUSED);
                var closing = executor.submit(() -> {
                    try {
                        jobs.change(owner, id, 1, JobEvent.Type.CLOSED);
                        return false;
                    } catch (OptimisticLockingFailureException expected) {
                        return true;
                    }
                });
                await().pollInSameThread().atMost(5, TimeUnit.SECONDS).until(() -> db.queryForObject("""
                        select exists(select 1 from pg_locks where not granted
                            and pg_backend_pid() = any(pg_blocking_pids(pid)))
                        """, Boolean.class));
                return closing;
            });
            assertThat(result.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "PAUSED");
        assertThat(jobs.detail(owner, id).status()).isEqualTo(JobStatus.PAUSED);
    }

    /** 인증된 원장의 공고 상태 전환 요청을 만든다. */
    private ResultActions act(String token, String action, int version) throws Exception {
        return mvc.perform(post(path + "/" + action).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"rowVersion\":" + version + "}"));
    }

    /** 게시판 공개 설정 전환 요청을 만든다. */
    private ResultActions visibility(String token, int version, boolean visible) throws Exception {
        return mvc.perform(patch(path + "/visibility").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rowVersion\":" + version + ",\"boardVisible\":" + visible + "}"));
    }
}
