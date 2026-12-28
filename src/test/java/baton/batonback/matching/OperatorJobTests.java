package baton.batonback.matching;

import baton.batonback.matching.domain.matchcase.MatchRepository;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 운영자의 실제 인증과 PostgreSQL 이력을 통해 공개 범위와 추천 집계를 검증한다. */
class OperatorJobTests extends HiringSupport {

    private static final String PATH = "/api/v1/admin/job-requests";
    @Autowired private MatchRepository matches;
    private String token;

    /** 운영자도 테스트용 로그인 경로를 거친다. */
    @BeforeEach
    void loginOperator() {
        token = bearer(member("OPERATOR"));
    }

    /** 미추천 비공개 공고도 대기 목록에 표시하되 조회만으로 매칭은 만들지 않는다. */
    @Test
    void showsUnmatchedAndAuditsOnlyTheDetail() throws Exception {
        var empty = open();
        var number = db.queryForObject("select public_no from job_request where id=?", Integer.class, empty);
        request("?status=WAITING&publicNo=" + number).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(empty.toString()))
                .andExpect(jsonPath("$.items[0].waitingSince").isNotEmpty())
                .andExpect(jsonPath("$.items[0].activeCount").value(0))
                .andExpect(jsonPath("$.items[0].subjects[0]").value("ART"));
        var content = request("/" + empty).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.publicNo").value(number))
                .andExpect(jsonPath("$.conditionVersion").value(1))
                .andExpect(jsonPath("$.history[0].type").value("OPENED"))
                .andExpect(jsonPath("$.slots").isNotEmpty())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(content).doesNotContain(academy.toString(), owner.id().toString(), teacher.toString(), ADDRESS,
                "은하미술", "054-111-2222", "academyId", "actorId", "title", "candidateCount");
        assertThat(db.queryForObject("select count(*) from match_case where job_request_id=?",
                Integer.class, empty)).isZero();
        assertThat(db.queryForObject("""
                select count(*) from audit_event where target_id=? and target_type='JOB_REQUEST'
                and action='VIEW_PRIVATE' and purpose='MATCH_MANAGEMENT'
                """, Integer.class, empty)).isOne();
    }

    /** 1차 채용 보고를 하기 전에도 면접을 마쳤다면 기존 추천 인원에서 빠진다. */
    @Test
    void releasesSeatOnAttendanceBeforeAnyHiringReport() throws Exception {
        request("/" + job).andExpect(jsonPath("$.summary.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.summary.activeCount").value(1));
        assertThat(matches.occupied(job)).isOne();
        held();
        request("/" + job).andExpect(jsonPath("$.summary.status").value("WAITING"))
                .andExpect(jsonPath("$.summary.waitingSince").isNotEmpty())
                .andExpect(jsonPath("$.summary.activeCount").value(0))
                .andExpect(jsonPath("$.summary.totalCount").value(1));
        assertThat(matches.occupied(job)).isZero();
    }

    /** 재검수로 보류된 공고에 대기 시간을 표시하지 않는다. */
    @Test
    void distinguishesHoldAndClosedJobs() throws Exception {
        var empty = open();
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        request("/" + empty).andExpect(jsonPath("$.summary.status").value("ON_HOLD"))
                .andExpect(jsonPath("$.summary.waitingSince").isEmpty());
        var number = db.queryForObject("select public_no from job_request where id=?", Integer.class, empty);
        request("?status=WAITING&publicNo=" + number).andExpect(jsonPath("$.items").isEmpty());
        for (var state : new String[]{"PAUSED", "CLOSED", "OPEN"}) {
            db.update("update job_request set status=? where id=?", state, empty);
            if (state.equals("OPEN")) db.update("update job_request set closes_at=now() where id=?", empty);
            request("/" + empty).andExpect(status().isNotFound());
            request("?publicNo=" + number).andExpect(jsonPath("$.items").isEmpty());
        }
    }

    /** 다음 커서는 필터를 통과한 마지막 공고를 가리키며 다른 역할의 접근을 막는다. */
    @Test
    void pagesAndRejectsUnauthorizedReads() throws Exception {
        var first = open();
        var second = open();
        var page = request("?status=WAITING&size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andReturn().getResponse();
        var cursor = json.readTree(page.getContentAsString()).get("nextCursor").asString();
        assertThat(cursor).isIn(first.toString(), second.toString());
        var next = cursor.equals(first.toString()) ? second : first;
        request("?status=WAITING&size=1&cursor=" + cursor)
                .andExpect(jsonPath("$.items[0].id").value(next.toString()))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        request("?size=51").andExpect(status().isBadRequest());
        request("?publicNo=0").andExpect(status().isBadRequest());
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", bearer(owner.id()))).andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/" + job).header("Authorization", bearer(teacher))).andExpect(status().isForbidden());
    }

    /** 공고 조회 요청에 유효한 운영자 인증을 담는다. */
    private ResultActions request(String suffix) throws Exception {
        return mvc.perform(get(PATH + suffix).header("Authorization", token));
    }
}
