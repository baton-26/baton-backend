package baton.batonback.job;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.academy.application.command.AcademyService;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.platform.CurrentUser;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 로그인 필터와 PostgreSQL을 거쳐 원장 전용 공고 초안 API를 검증한다. */
class JobDraftApiTests extends AuthenticatedApiSupport {

    private static final String JOBS = "/api/v1/job-requests";
    private static final String INITIAL = "{\"rowVersion\":0}";
    private static final String DETAILS = """
            {"title":"중등 수학·과학 강사","headcount":2,"boardVisible":true,
             "closesAt":"2027-01-04T14:59:59Z","dutyNote":"개념 및 심화 수업","extraNote":"교재 제공",
             "conditions":{"subjects":["SCIENCE","MATH"],"grades":["M2","M1"],
              "workType":"REGULAR","workRegionId":"4719010100",
              "slots":[{"weekday":1,"startMin":1020,"endMin":1200},{"weekday":1,"startMin":900,"endMin":1020}],
              "termType":"SHORT","startOn":"2027-01-04","endOn":"2027-02-01","payUnit":"HOURLY",
              "payMin":22000,"payMax":30000,"minCareerMonths":0,"extraDuties":["MATERIALS","STUDENT_COUNSEL"],
              "adjustments":{"teaching":"REQUIRED","schedule":"REQUIRED","pay":"NEGOTIABLE",
                  "term":"NEGOTIABLE","career":"REQUIRED","duties":"REQUIRED"}}}
            """;

    @Autowired private AcademyService academies;

    private UUID ownerId;
    private String owner;
    private UUID academy;

    /** 원장마다 검수를 신청하지 않은 학원을 한 곳 만든다. */
    @BeforeEach
    void prepare() {
        ownerId = member("OWNER");
        owner = bearer(ownerId);
        academy = academyFor(ownerId);
    }

    /** 업종 접미사가 없는 학원명도 실제 등록한 이름으로 검출할 수 있어야 한다. */
    private UUID academyFor(UUID id) {
        var input = new AcademyDetails(null, "별빛배움터", null, null, null, null, null, null);
        return academies.create(new CurrentUser(id, "OWNER"), input).id();
    }

    /** 학원만 지정해 저장한 뒤 모든 조건을 넣고 다시 읽어도 두 버전과 공고 번호가 일치한다. */
    @Test
    void resumeIncompleteDraftAndReadAllConditions() throws Exception {
        var response = create(owner, academy, "null").andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.details.boardVisible").value(false))
                .andExpect(jsonPath("$.details.conditions.subjects").isEmpty())
                .andExpect(jsonPath("$.missingFields", hasItem("details.title")))
                .andExpect(jsonPath("$.rowVersion").value(0)).andExpect(jsonPath("$.conditionVersion").value(1));
        String path = path(response);
        int publicNo = JsonPath.read(body(response), "$.publicNo");
        assertThat(publicNo).isPositive();
        var saved = edit(path, 0, DETAILS).andExpect(status().isOk())
                .andExpect(jsonPath("$.publicNo").value(publicNo)).andExpect(jsonPath("$.rowVersion").value(1))
                .andExpect(jsonPath("$.conditionVersion").value(2)).andExpect(jsonPath("$.missingFields").isEmpty());
        String reloaded = body(mvc.perform(get(path).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.details.boardVisible").value(true))
                .andExpect(jsonPath("$.details.conditions.subjects[0]").value("MATH"))
                .andExpect(jsonPath("$.details.conditions.slots[0].startMin").value(900))
                .andExpect(jsonPath("$.details.conditions.adjustments.pay").value("NEGOTIABLE"))
                .andExpect(jsonPath("$.ownerId").doesNotExist()).andExpect(jsonPath("$.academyName").doesNotExist()));
        assertThat(JsonPath.<Object>read(reloaded, "$")).isEqualTo(JsonPath.<Object>read(body(saved), "$"));
        assertThat(db.queryForObject("select count(*) from notification where job_request_id = ?",
                Integer.class, id(response))).isZero();
    }

    /** 본문 수정과 선택 순서 변경은 조건 버전을 유지하며, 하위 조건만 고쳐도 이전 행 버전은 무효다. */
    @Test
    void editsReplaceChildrenAndRejectStaleRequests() throws Exception {
        var first = create(owner, academy, DETAILS).andExpect(status().isCreated());
        String path = path(first);
        String notes = DETAILS.replace("교재 제공", "추가 설명").replace("\"M2\",\"M1\"", "\"M1\",\"M2\"");
        edit(path, 0, notes).andExpect(status().isOk()).andExpect(jsonPath("$.rowVersion").value(1))
                .andExpect(jsonPath("$.conditionVersion").value(1));
        String next = notes.replace("1020", "1050").replace("\"M2\"", "\"M3\"");
        edit(path, 1, next).andExpect(status().isOk()).andExpect(jsonPath("$.rowVersion").value(2))
                .andExpect(jsonPath("$.conditionVersion").value(2));
        edit(path, 1, DETAILS).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        send(delete(path), owner, INITIAL).andExpect(status().isConflict());
        mvc.perform(get(path).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.details.conditions.grades[1]").value("M3"))
                .andExpect(jsonPath("$.details.conditions.slots[0].endMin").value(1050));
        edit(path, 2, "{}").andExpect(status().isOk()).andExpect(jsonPath("$.rowVersion").value(3));
        assertNoChildren(id(first));
    }

    /** 마지막 초안을 지워야만 학원을 삭제할 수 있다. */
    @Test
    void onlyLastDraftRemovalAllowsAcademyDeletion() throws Exception {
        var first = create(owner, academy, DETAILS).andExpect(status().isCreated());
        var second = create(owner, academy, DETAILS).andExpect(status().isCreated());
        String academyPath = "/api/v1/academies/" + academy;
        send(delete(academyPath), owner, INITIAL).andExpect(status().isConflict());
        send(delete(path(first)), owner, INITIAL).andExpect(status().isNoContent());
        assertNoChildren(id(first));
        mvc.perform(get(path(first)).header("Authorization", owner)).andExpect(status().isNotFound());
        send(delete(academyPath), owner, INITIAL).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOB_REQUEST_EXISTS"));
        send(delete(path(second)), owner, INITIAL).andExpect(status().isNoContent());
        send(delete(academyPath), owner, INITIAL).andExpect(status().isNoContent());
    }

    /** 역할 오류, 타인 소유, 존재하지 않는 자원을 구별하고 목록에 타인 초안이 섞이지 않게 한다. */
    @Test
    void preventsOwnerAndRoleBypass() throws Exception {
        String path = path(create(owner, academy, DETAILS).andExpect(status().isCreated()));
        String other = bearer(member("OWNER"));
        String instructor = bearer(member("INSTRUCTOR"));
        mvc.perform(get(JOBS)).andExpect(status().isUnauthorized());
        create(instructor, academy, "{}").andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", instructor)).andExpect(status().isForbidden());
        mvc.perform(get(JOBS).header("Authorization", other)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        create(other, academy, "{}").andExpect(status().isNotFound());
        create(owner, UUID.randomUUID(), "{}").andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization", other)).andExpect(status().isNotFound());
        send(put(path), other, "{\"rowVersion\":0,\"details\":{}}").andExpect(status().isNotFound());
        send(delete(path), other, INITIAL).andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rowVersion").value(0));
    }

    /** 상태를 지정하면 소유 학원 전체에서 해당 상태만 조회하고 초안 편집 권한은 그대로 제한한다. */
    @Test
    void listsOnlyDraftsWithStableCursor() throws Exception {
        UUID another = member("OWNER");
        String token = bearer(another);
        var first = create(token, academyFor(another), DETAILS).andExpect(status().isCreated());
        var second = create(token, academyFor(another), "{}").andExpect(status().isCreated());
        create(owner, academy, DETAILS).andExpect(status().isCreated());
        String page = body(mvc.perform(get(JOBS).param("size", "1").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].details").doesNotExist()));
        String cursor = JsonPath.read(page, "$.nextCursor");
        String rest = body(mvc.perform(get(JOBS).param("size", "1").param("cursor", cursor)
                        .header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.nextCursor").isEmpty()));
        assertThat(java.util.List.of(UUID.fromString(cursor), UUID.fromString(JsonPath.read(rest, "$.items[0].id"))))
                .containsExactlyInAnyOrder(id(first), id(second));
        db.update("update job_request set status='OPEN' where id=?", id(first));
        mvc.perform(get(JOBS).param("status", "DRAFT").header("Authorization", token))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(id(second).toString()));
        mvc.perform(get(JOBS).header("Authorization", token)).andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get(path(first)).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"));
        send(put(path(first)), token, "{\"rowVersion\":0,\"details\":{}}").andExpect(status().isConflict());
        send(delete(path(first)), token, INITIAL).andExpect(status().isConflict());
        send(delete(path(first)), owner, INITIAL).andExpect(status().isNotFound());
    }

    /** 요청에 원문을 넣어도 오류에는 입력 경로와 사유만 보이고 잘못된 조건이 일부 저장되지 않는다. */
    @Test
    void rejectsInvalidFieldsWithoutChangingDraft() throws Exception {
        var original = create(owner, academy, DETAILS).andExpect(status().isCreated());
        String path = path(original);
        invalid(path, "{\"title\":\"010-1234-5678\"}", "details.title");
        invalid(path, "{\"dutyNote\":\"별빛 배움터\"}", "details.dutyNote");
        invalid(path, "{\"extraNote\":\"visit@example.invalid\"}", "details.extraNote");
        invalid(path, conditional("\"subjects\":[\"OTHER\"],\"otherSubjectName\":\"샘플학원\""), "details.conditions.otherSubjectName");
        invalid(path, conditional("\"payMin\":20000,\"payMax\":15000"), "details.conditions.payMax");
        invalid(path, conditional("\"workRegionId\":\"0000000000\""), "details.conditions.workRegionId");
        invalid(path, conditional("\"termType\":\"SHORT\""), "details.conditions.endOn");
        invalid(path, conditional("\"workType\":\"UNKNOWN\""), "details.conditions.workType");
        invalid(path, conditional("\"payUnit\":\"DAILY\""), "details.conditions.payUnit");
        invalid(path, conditional("\"extraDuties\":[\"MATERIALS\",\"NONE\"]"), "details.conditions.extraDuties");
        invalid(path, conditional("\"adjustments\":{\"term\":null}"), "details.conditions.adjustments");
        invalid(path, conditional("\"grades\":[\"M1\",null]"), "details.conditions.grades");
        invalid(path, conditional("\"slots\":[{\"weekday\":1,\"endMin\":700}]"), "details.conditions.slots");
        invalid(path, DETAILS.replace("900,\"endMin\":1020", "900,\"endMin\":1021"), "details.conditions.slots");
        invalid(path, conditional("\"subjects\":[\"ART\",\"ART\"]"), "details.conditions.subjects");
        assertThat(body(mvc.perform(get(path).header("Authorization", owner)).andExpect(status().isOk())))
                .doesNotContain("010-1234").contains("중등 수학·과학 강사");
        mvc.perform(get(path).header("Authorization", owner)).andExpect(jsonPath("$.rowVersion").value(0))
                .andExpect(jsonPath("$.details.conditions.slots", hasSize(2)));
    }

    /** 정수가 필요한 입력을 조용히 잘라서 저장하면 제시한 급여와 모집 인원이 달라진다. */
    @Test
    void rejectsFractionalNumbers() throws Exception {
        create(owner, academy, "{\"headcount\":1.8}").andExpect(status().isBadRequest());
        create(owner, academy, conditional("\"payMin\":25000.5")).andExpect(status().isBadRequest());
        create(owner, academy, conditional("\"slots\":[{\"weekday\":1,\"startMin\":0.5,\"endMin\":60}]"))
                .andExpect(status().isBadRequest());
    }

    /** 실제 웹 로그인 쿠키만으로는 쓰지 못하고 CSRF 헤더까지 받은 요청만 저장한다. */
    @Test
    void cookieLoginRequiresCsrfForDraftWrites() throws Exception {
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn().getResponse();
        var cookie = csrf.getCookie("__Host-baton-csrf");
        String header = JsonPath.read(csrf.getContentAsString(), "$.header");
        String mask = JsonPath.read(csrf.getContentAsString(), "$.token");
        var login = mvc.perform(post("/api/v1/auth/login").cookie(cookie).header(header, mask)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + address(ownerId) + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var access = login.getCookie("__Host-baton-access");
        String payload = "{\"academyId\":\"" + academy + "\"}";
        mvc.perform(post(JOBS).cookie(access).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(post(JOBS).cookie(access, cookie).header(header, mask)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"));
        mvc.perform(get(JOBS).cookie(access)).andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(1)));
    }

    /** 제출한 버전이나 양식이 빠지면 원래 데이터를 지우지 않는다. */
    @Test
    void rejectsMissingWriteFieldsAndInvalidPageSizes() throws Exception {
        send(post(JOBS), owner, "{}").andExpect(status().isBadRequest());
        String path = path(create(owner, academy, DETAILS).andExpect(status().isCreated()));
        send(put(path), owner, INITIAL).andExpect(status().isBadRequest());
        send(put(path), owner, "{\"details\":{}}").andExpect(status().isBadRequest());
        send(delete(path), owner, "{}").andExpect(status().isBadRequest());
        send(delete(path), owner, "{\"rowVersion\":0.5}").andExpect(status().isBadRequest());
        mvc.perform(get(JOBS).param("size", "0").header("Authorization", owner)).andExpect(status().isBadRequest());
        mvc.perform(get(JOBS).param("size", "51").header("Authorization", owner)).andExpect(status().isBadRequest());
        mvc.perform(get(path).header("Authorization", owner)).andExpect(jsonPath("$.rowVersion").value(0))
                .andExpect(jsonPath("$.details.conditions.subjects", hasSize(2)));
    }

    /** 한 가지 조건만 있는 양식으로 감싼다. */
    private String conditional(String fields) {
        return "{\"conditions\":{" + fields + "}}";
    }

    /** 오류 형식과 민감한 입력값을 반사하지 않는 동작을 확인한다. */
    private void invalid(String path, String details, String field) throws Exception {
        var result = edit(path, 0, details).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertThat(body(result)).doesNotContain("별빛", "010-1234", "example.invalid", "샘플학원");
    }

    /** 부모 삭제나 전체 초기화 후 남은 하위 데이터가 없어야 한다. */
    private void assertNoChildren(UUID id) {
        for (String table : new String[]{"job_subject", "job_grade", "job_slot"}) {
            assertThat(db.queryForObject("select count(*) from " + table + " where job_request_id = ?",
                    Integer.class, id)).as(table).isZero();
        }
    }

    /** 원장과 학원을 지정한 초안 생성 요청이다. */
    private ResultActions create(String token, UUID academyId, String details) throws Exception {
        return send(post(JOBS), token, "{\"academyId\":\"" + academyId + "\",\"details\":" + details + "}");
    }

    /** 현재 로그인한 원장의 전체 수정 요청이다. */
    private ResultActions edit(String path, int version, String details) throws Exception {
        return send(put(path), owner, "{\"rowVersion\":" + version + ",\"details\":" + details + "}");
    }

    /** 실제 인증 필터를 통과하도록 요청을 전송한다. */
    private ResultActions send(MockHttpServletRequestBuilder request, String token, String content) throws Exception {
        return mvc.perform(request.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(content));
    }

    /** UTF-8로 받은 JSON을 읽는다. */
    private String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** 생성된 공고의 UUID를 추출한다. */
    private UUID id(ResultActions result) throws Exception {
        return UUID.fromString(JsonPath.read(body(result), "$.id"));
    }

    /** 공고 번호 대신 내부 UUID로 이어 쓰기 경로를 만든다. */
    private String path(ResultActions result) throws Exception {
        return JOBS + "/" + id(result);
    }
}
