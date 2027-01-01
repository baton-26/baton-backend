package baton.batonback.matching;

import baton.batonback.safety.domain.Review;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 같은 면접에서 당사자, 다른 회원, 운영자가 받는 응답과 실제 열람 기록을 함께 검증한다. */
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class PrivacyBoundaryTests extends SanctionSupport {

    private static final String INTERVIEWS = "/api/v1/interviews/";
    private static final String COUNTERPART = "/counterpart";
    private static final String INBOX = "/api/v1/notifications";
    private static final String SCHOOL = "은하미술학원";
    private static final String SCHOOL_PHONE = "054-111-2222";
    private static final String NEW_PHONE = "01000000003";

    /** 양측이 동의해도 제3자에게는 없는 면접과 같은 오류를 보내며 비로그인 요청은 인증 단계에서 막는다. */
    @ParameterizedTest(name = "다른 {0} 계정의 조회")
    @ValueSource(strings = {"OWNER", "INSTRUCTOR"})
    void thirdPartyCannotDistinguishAnotherInterviewFromAMissingOne(String role) throws Exception {
        agreed();
        var other = member(role);
        String token = bearer(other);
        var missing = UUID.randomUUID();
        for (String suffix : List.of("", "/disclosure/status", "/disclosure" + COUNTERPART)) {
            String path = INTERVIEWS + id + suffix;
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            var denied = notFound(token, path);
            var unknown = notFound(token, INTERVIEWS + missing + suffix);
            assertThat(denied.get("detail").asString()).isEqualTo(unknown.get("detail").asString());
        }
        assertThat(auditCount(other, id, "DENIED")).isOne();
        assertThat(auditCount(other, id, "SUCCESS")).isZero();
        assertThat(active()).isEqualTo(2);
    }

    /** 동의 상태가 바뀌어도 익명 상세·목록·알림에서는 개인 정보를 내려주지 않는다. */
    @Test
    void accessIsConfinedToTheCurrentCounterpartAndTheirLatestConsent() throws Exception {
        confirmed();
        agree(owner.id(), preview(owner)).andExpect(status().isOk());
        assertAnonymousViews();
        assertHidden(teacher);
        agree(teacher, preview(instructor())).andExpect(status().isOk());

        assertAnonymousViews();
        var original = contact(owner.id());
        assertThat(original.propertyNames()).containsExactlyInAnyOrder("name", "phone", "disclosureVersion");
        assertThat(original.get("name").asString()).isEqualTo(NAME);
        assertThat(original.get("phone").asString()).isEqualTo(PHONE);
        var school = contact(teacher);
        assertThat(school.propertyNames()).containsExactlyInAnyOrder(
                "academyName", "academyContact", "venue", "disclosureVersion", "venueRevision");
        assertThat(school.get("academyName").asString()).isEqualTo(SCHOOL);
        assertThat(school.get("academyContact").asString()).isEqualTo(SCHOOL_PHONE);
        assertThat(school.get("venue").asString()).isEqualTo(VENUE);

        var previous = preview(instructor());
        edit(teacher, 2, NEW_PHONE).andExpect(status().isOk());
        agree(teacher, previous).andExpect(status().isConflict());
        assertHidden(owner.id());
        assertHidden(teacher);
        assertAnonymousViews();

        agree(teacher, preview(instructor())).andExpect(status().isOk());
        var updated = contact(owner.id());
        assertThat(updated.get("disclosureVersion")).isNotEqualTo(original.get("disclosureVersion"));
        assertThat(updated.get("phone").asString()).isEqualTo(NEW_PHONE);
        assertThat(updated.toString()).doesNotContain(PHONE);
        assertThat(auditCount(owner.id(), id, "SUCCESS")).isEqualTo(2);
        assertThat(auditCount(owner.id(), id, "DENIED")).isOne();
        assertThat(auditCount(teacher, id, "SUCCESS")).isOne();
        assertThat(auditCount(teacher, id, "DENIED")).isEqualTo(2);
    }

    /** 같은 공개 알림을 양쪽이 받아도 상대방의 알림 번호로 읽음 처리할 수 없다. */
    @Test
    void recipientAndContactAccessAreCheckedSeparately() throws Exception {
        agreed();
        var inbox = fetch(bearer(owner.id()), INBOX);
        var notice = inbox.get("items").values().stream()
                .filter(item -> item.get("kind").asString().equals("DISCLOSURE_READY")).findFirst().orElseThrow();
        String url = INBOX + "/" + notice.get("id").asString() + "/read";
        String other = bearer(teacher);
        for (String path : List.of(url, INBOX + "/" + UUID.randomUUID() + "/read")) {
            mvc.perform(post(path).header("Authorization", other)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        assertThat(db.queryForObject("select read_at is null from notification where id=?", Boolean.class,
                UUID.fromString(notice.get("id").asString()))).isTrue();

        var exclusion = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        profiles.remove(instructor(), exclusion.id());
        var receipt = body(mvc.perform(post(url).header("Authorization", bearer(owner.id()))).andExpect(status().isOk()));
        assertAnonymous(receipt);
        assertHidden(owner.id());
        assertThat(auditCount(owner.id(), id, "DENIED")).isOne();
        assertThat(auditCount(owner.id(), id, "SUCCESS")).isZero();
    }

    /** 운영자에게 신고를 검토할 권한이 있어도 당사자용 연락처는 열리지 않고 서로 다른 감사가 남는다. */
    @Test
    void reportDetailsAndPartyDisclosureHaveSeparatePermissions() throws Exception {
        agreed();
        var report = resolve(owner, Review.Action.WARNING);
        String path = "/api/v1/admin/reports/" + report;
        String admin = bearer(operator.id());
        var detail = fetch(admin, path);
        assertThat(detail.at("/decision/internalNote").asString()).isEqualTo("내부 메모");
        assertThat(detail.at("/decision/resolution").asString()).isEqualTo("비공개 처리 근거");
        assertThat(detail.get("reportedSnapshot").isObject()).isTrue();
        assertThat(detail.toString()).doesNotContain(NAME, PHONE, SCHOOL, SCHOOL_PHONE, ADDRESS, VENUE);
        read(operator.id(), COUNTERPART).andExpect(status().isForbidden());
        assertThat(auditCount(operator.id(), report, "SUCCESS")).isOne();
        assertThat(auditCount(operator.id(), id, "DENIED")).isOne();
        assertThat(auditCount(operator.id(), id, "SUCCESS")).isZero();

        String replyPath = "/api/v1/reports/" + detail.get("reportNo").asString();
        var reply = fetch(bearer(owner.id()), replyPath);
        assertThat(reply.get("reporterReply").asString()).isEqualTo("검토를 완료했습니다.");
        assertThat(reply.size()).isEqualTo(3);
        notFound(bearer(teacher), replyPath);
        for (UUID party : List.of(owner.id(), teacher)) {
            var token = bearer(party);
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
            var items = fetch(token, INBOX);
            assertThat(items.toString()).doesNotContain("내부 메모", "비공개 처리 근거", "불쾌한 연락",
                    "reportedSnapshot", report.toString(), operator.id().toString());
            assertAnonymous(items);
        }
    }

    /** 경로가 잘못돼 발생한 404가 아닌 서비스의 열람 거부 응답을 확인한다. */
    private void assertHidden(UUID actor) throws Exception {
        read(actor, COUNTERPART).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    /** 공개 정보는 캐시를 허용하지 않는 별도 응답으로만 조회한다. */
    private JsonNode contact(UUID actor) throws Exception {
        return body(read(actor, COUNTERPART).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")));
    }

    /** 원장은 자신이 지정한 장소를 볼 수 있다. 이 검사는 강사의 익명 화면을 기준으로 한다. */
    private void assertAnonymousViews() throws Exception {
        var token = bearer(teacher);
        var detail = fetch(token, INTERVIEWS + id);
        assertThat(detail.at("/summary/id").asString()).isEqualTo(id.toString());
        var list = fetch(token, "/api/v1/interviews");
        assertThat(list.at("/items/0/id").asString()).isEqualTo(id.toString());
        assertAnonymous(detail);
        assertAnonymous(list);
        assertAnonymous(fetch(token, INBOX));
    }

    /** 값이 비어 있는 필드와 중첩된 필드, 다른 이름으로 직렬화된 실제 값도 검사한다. */
    private void assertAnonymous(JsonNode response) {
        assertThat(response.toString()).doesNotContain("\"academyId\"", "\"ownerId\"", "\"instructorId\"",
                "\"academyName\"", "\"academyContact\"", "\"phone\"", "\"email\"", "\"address\"", "\"venue\"",
                NAME, PHONE, NEW_PHONE, SCHOOL, SCHOOL_PHONE, ADDRESS, VENUE, teacher.toString(), owner.id().toString(),
                academy.toString(), job.toString());
    }

    /** 숨겨진 자원과 없는 자원 모두 같은 코드와 비공개 응답을 사용한다. */
    private JsonNode notFound(String token, String path) throws Exception {
        var result = body(mvc.perform(get(path).header("Authorization", token)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND")));
        assertAnonymous(result);
        return result;
    }

    /** 본인 또는 운영자의 정상 조회를 실제 필터로 보낸다. */
    private JsonNode fetch(String token, String path) throws Exception {
        return body(mvc.perform(get(path).header("Authorization", token)).andExpect(status().isOk()));
    }

    /** 최종 화면으로 전달되는 JSON 본문을 검사한다. */
    private JsonNode body(ResultActions action) throws Exception {
        return json.readTree(action.andReturn().getResponse().getContentAsByteArray());
    }

    /** 접속자와 대상, 결과가 모두 같은 비공개 열람 기록만 센다. */
    private int auditCount(UUID actor, UUID target, String result) {
        return db.queryForObject("""
                select count(*) from audit_event
                where actor_id=? and target_id=? and action='VIEW_PRIVATE' and result=?
                """, Integer.class, actor, target, result);
    }
}
