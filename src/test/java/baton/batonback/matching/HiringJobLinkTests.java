package baton.batonback.matching;

import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.matching.domain.matchcase.Attendance;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 원장이 면접 결과에서 해당 공고를 찾아 모집 종료를 선택하는 흐름을 검증한다. */
class HiringJobLinkTests extends HiringSupport {

    private static final String REPORT = "hiring-result";

    /** 같은 학원과 강사의 면접이 여러 건이어도 각 결과는 그 면접의 공고와 연결된다. */
    @Test
    void linksEachResultToItsOwnJobOnlyForTheOwner() throws Exception {
        held();
        // PostgreSQL의 매칭 UUID 오름차순을 기준으로 두 페이지의 공고를 각각 확인한다.
        var expected = new TreeMap<String, String>();
        expected.put(id.toString(), job.toString());
        job = open();
        id = match(job);
        var slot = confirmInterview();
        expireAll();
        attendance.record(owner, id, new Attendance(1, slot, Attendance.Status.HELD, null, null));

        expected.put(id.toString(), job.toString());

        results(owner.id(), "?size=1").andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(expected.firstKey()))
                .andExpect(jsonPath("$.items[0].jobRequestId").value(expected.firstEntry().getValue()))
                .andExpect(jsonPath("$.nextCursor").value(expected.firstKey()));
        results(owner.id(), "?size=1&cursor=" + expected.firstKey()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(expected.lastKey()))
                .andExpect(jsonPath("$.items[0].jobRequestId").value(expected.lastEntry().getValue()))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        results(teacher, "").andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[*].jobRequestId").doesNotHaveJsonPath());
        result(teacher).andExpect(status().isOk()).andExpect(jsonPath("$.jobRequestId").doesNotHaveJsonPath());
        var outsider = member("OWNER");
        results(outsider, "").andExpect(jsonPath("$.items").isEmpty());
        result(outsider).andExpect(status().isNotFound());
    }

    /** 원장이 실제로 조회한 공고의 행 버전을 전송하고 재시도해도 같은 공고만 한 번 닫힌다. */
    @Test
    void closesOnlyTheLinkedJobAndReturnsItOnRetry() throws Exception {
        held();
        var other = open();
        long version = linkedJobVersion(JobStatus.OPEN);
        String body = closeWith(version);
        for (int attempt = 0; attempt < 2; attempt++) {
            decision(owner.id(), REPORT, body).andExpect(status().isOk())
                    .andExpect(jsonPath("$.jobRequestId").value(job.toString()))
                    .andExpect(jsonPath("$.summary").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.id").value(id.toString()))
                    .andExpect(jsonPath("$.status").value("AWAITING_CONFIRMATION"));
        }
        assertThat(linkedJobVersion(JobStatus.CLOSED)).isEqualTo(version + 1);
        assertThat(jobs.detail(owner, other).status()).isEqualTo(JobStatus.OPEN);
        assertThat(notices("HIRING_CONFIRM_REQUEST")).isOne();
    }

    /** 제출 전에 공고가 바뀌면 보고를 함께 취소하고 다시 읽은 중지 공고의 버전으로만 종료한다. */
    @Test
    void staleVersionRollsBackAndAllowsRetryAfterReload() throws Exception {
        held();
        long before = linkedJobVersion(JobStatus.OPEN);
        jobs.change(owner, job, before, JobEvent.Type.PAUSED);
        decision(owner.id(), REPORT, closeWith(before)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        result(owner.id()).andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(notices("HIRING_CONFIRM_REQUEST")).isZero();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='HIRING_REPORTED'")).isZero();

        long latest = linkedJobVersion(JobStatus.PAUSED);
        decision(owner.id(), REPORT, closeWith(latest)).andExpect(status().isOk());
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
    }

    /** 이미 종료된 모집은 그대로 두고 채용 결과만 보고할 수 있다. */
    @Test
    void keepsTheLinkWhenHiringAfterRecruitmentClosed() throws Exception {
        held();
        jobs.change(owner, job, linkedJobVersion(JobStatus.OPEN), JobEvent.Type.CLOSED);
        long closedVersion = linkedJobVersion(JobStatus.CLOSED);
        decision(owner.id(), REPORT, """
                {"outcome":"HIRED","closeJob":false}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.jobRequestId").value(job.toString()));
        assertThat(linkedJobVersion(JobStatus.CLOSED)).isEqualTo(closedVersion);
    }

    /** 결과 목록은 실제 로그인한 원장 또는 강사의 범위로 제한한다. */
    private ResultActions results(UUID actor, String query) throws Exception {
        return mvc.perform(get("/api/v1/interviews/hiring-results" + query).header("Authorization", bearer(actor)))
                .andExpect(status().isOk());
    }

    /** 채용 결과의 공고 ID로만 원장용 공고 상세를 열어 현재 상태와 버전을 읽는다. */
    private long linkedJobVersion(JobStatus expected) throws Exception {
        var response = result(owner.id()).andExpect(status().isOk())
                .andExpect(jsonPath("$.jobRequestId").value(job.toString()))
                .andReturn().getResponse().getContentAsString();
        String linked = json.readTree(response).get("jobRequestId").asString();
        var detail = mvc.perform(get("/api/v1/job-requests/{id}", linked).header("Authorization", bearer(owner.id())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(expected.name()))
                .andExpect(jsonPath("$.rowVersion").isNumber()).andReturn().getResponse().getContentAsString();
        return json.readTree(detail).get("rowVersion").asLong();
    }

    /** 공고 ID를 입력받지 않고 매칭 ID와 원장이 확인한 버전으로 종료한다. */
    private String closeWith(long version) {
        return """
                {"outcome":"HIRED","closeJob":true,"jobVersion":%d}
                """.formatted(version);
    }
}
