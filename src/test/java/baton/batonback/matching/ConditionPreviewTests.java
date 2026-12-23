package baton.batonback.matching;

import baton.batonback.job.domain.JobDetails;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 추천과 조율 중인 면접이 섞인 상태에서 양쪽의 미리보기를 검증한다. */
class ConditionPreviewTests extends InterviewSupport {

    @Autowired private JsonMapper json;

    /** 대조를 반복해도 매칭과 공고가 그대로이며 기존 의사는 상대에게 알려 주지 않는다. */
    @Test
    void previewsBothStagesWithoutWrites() throws Exception {
        confirmInterview();
        var other = searching(27000);
        assertThat(batch.fill(job)).isOne();
        var another = db.queryForObject("select id from match_case where instructor_id=?", UUID.class, other);
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, another);
        responses.respond(new baton.batonback.platform.CurrentUser(other, "INSTRUCTOR"), another, round, Intent.WANT);
        var before = snapshot();
        var payload = form().replace("\"pay\":\"REQUIRED\"", "\"pay\":\"NEGOTIABLE\"");
        var token = bearer(owner.id());
        var key = "";
        for (int i = 0; i < 2; i++) {
            var body = preview(token, payload).andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(true))
                    .andExpect(jsonPath("$.impact.reconfirm").value(1)).andExpect(jsonPath("$.impact.keep").value(1))
                    .andExpect(jsonPath("$.impact.targets.length()").value(2))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(body).doesNotContain("WANT", "Intent", "은하", ADDRESS, VENUE, "054-111", "비공개 소개",
                    teacher.toString(), academy.toString(), other.toString(), id.toString());
            var confirmation = json.readTree(body).at("/impact/confirmation").asString();
            if (i == 0) key = confirmation;
            assertThat(confirmation).isNotBlank().isEqualTo(key);
        }
        assertThat(snapshot()).isEqualTo(before);
    }

    /** 강사의 변경, 잘못된 버전과 타 역할의 접근을 검사한다. */
    @Test
    void checksTeacherAndOwner() throws Exception {
        var me = profiles.get(instructor());
        var input = json.writeValueAsString(Map.of("conditionVersion", 1, "updatedAt", me.updatedAt(),
                "preferences", conditions(31000)));
        var path = "/api/v1/instructors/me/profile/preview";
        mvc.perform(post(path).header("Authorization", bearer(teacher)).contentType(MediaType.APPLICATION_JSON)
                        .content(input)).andExpect(status().isOk()).andExpect(jsonPath("$.impact.keep").value(1))
                .andExpect(jsonPath("$.before.minHourlyPay").value(29000))
                .andExpect(jsonPath("$.after.minHourlyPay").value(31000));
        mvc.perform(post(path).header("Authorization", bearer(owner.id())).contentType(MediaType.APPLICATION_JSON)
                        .content(input)).andExpect(status().isForbidden());
        preview(bearer(member("OWNER")), form()).andExpect(status().isNotFound());
        var token = bearer(owner.id());
        preview(token, form().replace("\"rowVersion\":1", "\"rowVersion\":0")).andExpect(status().isConflict());
        preview(token, form().replace("30000", "100")).andExpect(status().isBadRequest());
        assertThat(profiles.get(instructor())).isEqualTo(me);
    }

    /** 안내 문구와 동일 입력은 추천에 영향이 없고 처음 작성하는 프로필에도 행이 생기지 않는다. */
    @Test
    void ignoresTextAndDoesNotCreateProfiles() throws Exception {
        var token = bearer(owner.id());
        for (var input : List.of(form(), form().replace("초등 미술 수업", "새 수업"))) {
            preview(token, input).andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(false))
                    .andExpect(jsonPath("$.impact.targets").isEmpty());
        }
        var fresh = member("INSTRUCTOR");
        mvc.perform(post("/api/v1/instructors/me/profile/preview").header("Authorization", bearer(fresh))
                .contentType(MediaType.APPLICATION_JSON).content("{\"conditionVersion\":0,\"preferences\":{}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.impact.targets").isEmpty());
        assertThat(db.queryForObject("select count(*) from instructor_profile where account_id=?", Integer.class, fresh)).isZero();
    }

    /** 서버의 기준 양식으로 전체 교체 요청을 만든다. */
    private String form() {
        JobDetails details = jobs.detail(owner, job).details();
        return json.writeValueAsString(Map.of("rowVersion", 1, "details", details));
    }

    /** 실제 API 필터를 거쳐 미리보기를 호출한다. */
    private ResultActions preview(String token, String body) throws Exception {
        return mvc.perform(post("/api/v1/job-requests/" + job + "/conditions/preview")
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 테스트 전용 저장소에서 행 추가와 기존 값 변경을 모두 검출한다. */
    private List<String> snapshot() {
        return List.of("job_request", "job_event", "match_case", "match_round", "interview", "disclosure_consent",
                "progress_event", "notification", "notification_delivery").stream()
                .map(table -> db.queryForObject("select coalesce(jsonb_agg(t order by to_jsonb(t))::text,'[]') from "
                        + table + " t", String.class)).toList();
    }
}
