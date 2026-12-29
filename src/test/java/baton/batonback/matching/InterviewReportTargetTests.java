package baton.batonback.matching;

import baton.batonback.matching.domain.matchcase.Attendance;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 면접 화면에서 신고한 회차와 실제 접수 증빙의 회차가 일치하는지 확인한다. */
class InterviewReportTargetTests extends HiringSupport {

    private static final String TARGETS = "/report-targets";

    /** 본인이 로그인한 상태로 면접 API를 조회한다. */
    private ResultActions view(UUID actor, String path) throws Exception {
        return mvc.perform(get("/api/v1/interviews" + path).header("Authorization", bearer(actor)));
    }

    /** 면접 목록, 상세, 채용 결과와 보고 직후의 회차가 서로 같아야 한다. */
    @Test
    void returnsTheMatchedRoundToBothParticipants() throws Exception {
        String round = db.queryForObject("select id from match_round where case_id=?", UUID.class, id).toString();
        for (var actor : List.of(owner.id(), teacher)) {
            view(actor, "").andExpect(jsonPath("$.items[0].roundId").value(round));
            view(actor, "/" + id).andExpect(jsonPath("$.summary.roundId").value(round));
        }
        held();
        decision(owner.id(), "hiring-result", """
                {"outcome":"HIRED","closeJob":false}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.roundId").value(round));
        for (var actor : List.of(owner.id(), teacher)) {
            result(actor).andExpect(jsonPath("$.roundId").value(round));
            view(actor, "/hiring-results").andExpect(jsonPath("$.items[0].roundId").value(round));
        }
    }

    /** 미진행 사유나 신상 정보는 돌려주지 않고 종료된 면접의 익명 번호만 제공한다. */
    @Test
    void canReportAfterNoShowWithoutPriorRecommendationData() throws Exception {
        var slot = agreed().selectedSlotId();
        expireAll();
        attendance.record(owner, id, new Attendance(1, slot, Attendance.Status.NOT_HELD,
                Attendance.Reason.NO_SHOW, Attendance.Next.CLOSE));
        view(owner.id(), "/" + id).andExpect(status().isNotFound());
        result(owner.id()).andExpect(status().isNotFound());
        var response = view(owner.id(), TARGETS).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].caseId").value(id.toString()))
                .andExpect(jsonPath("$.items[0].matchNo").isNumber())
                .andExpect(jsonPath("$.items[0].matchedAt").exists())
                .andReturn().getResponse().getContentAsString();
        var target = json.readTree(response).get("items").get(0);
        assertThat(target.size()).isEqualTo(4);
        var round = UUID.fromString(target.get("roundId").asString());
        report(round);
        view(member("INSTRUCTOR"), TARGETS).andExpect(jsonPath("$.items").isEmpty());
        view(member("OWNER"), TARGETS + "?cursor=" + round).andExpect(status().isBadRequest());
        view(member("OPERATOR"), TARGETS).andExpect(status().isForbidden());
        view(teacher, TARGETS + "?size=0").andExpect(status().isBadRequest());
    }

    /** 같은 매칭을 재개했어도 과거 면접에 대한 신고가 새 회차로 옮겨가면 안 된다. */
    @Test
    void separatesRoundsOfTheSameMatchAcrossPages() throws Exception {
        var original = db.queryForObject("select id from match_round where case_id=?", UUID.class, id);
        confirmInterview();
        var excluded = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        profiles.remove(instructor(), excluded.id());
        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(31500), null, null);
        assertThat(match(job)).isEqualTo(id);
        var latest = db.queryForObject("select id from match_round where case_id=? order by round_no desc limit 1",
                UUID.class, id);
        assertThat(latest).isNotEqualTo(original);
        view(teacher, TARGETS + "?size=1").andExpect(jsonPath("$.items[0].roundId").value(latest.toString()))
                .andExpect(jsonPath("$.nextCursor").value(latest.toString()));
        view(teacher, TARGETS + "?size=1&cursor=" + latest)
                .andExpect(jsonPath("$.items[0].roundId").value(original.toString()))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        report(original);
    }

    /** 신고 API가 저장한 회차가 화면에서 선택한 회차와 일치해야 한다. */
    private void report(UUID round) throws Exception {
        mvc.perform(post("/api/v1/reports").header("Authorization", bearer(owner.id()))
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"requestId":"%s","caseId":"%s","roundId":"%s","category":"OTHER",
                         "reportType":"NO_SHOW","reason":"면접 불참 확인 요청"}
                        """.formatted(UUID.randomUUID(), id, round)))
                .andExpect(status().isOk());
        assertThat(db.queryForObject("select target_round_id from abuse_report where target_case_id=?",
                UUID.class, id)).isEqualTo(round);
    }
}
