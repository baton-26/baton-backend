package baton.batonback;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** 가입부터 채용까지 각 화면의 응답으로 다음 요청을 만든다. 추천은 모집 커밋 후 실제 작업자가 생성한다. */
@TestPropertySource(properties = {"baton.signup.enabled=true", "baton.matching.enabled=true",
        "baton.matching.delay=PT1H", "baton.matching.deadline-delay=PT1H"})
class HiringJourneyTests extends WebJourneySupport {

    private static final String JOBS = "/api/v1/job-requests";
    private static final String RECOMMENDATIONS = "/api/v1/recommendations";
    private static final String INTERVIEWS = "/api/v1/interviews/";
    private static final String CONTACT = "/api/v1/accounts/me/contact";
    private static final String VENUE = "별관 상담실";
    private static final String ACADEMY_NAME = "은하배움터";
    private static final String TEACHER_NAME = "테스트강사";
    private static final String PHONE = "01000000001";

    @MockitoSpyBean private Clock clock;

    /** 과목을 다르게 해 같은 DB에서 모집을 유지해도 다음 사례의 자동 추천과 겹치지 않게 한다. */
    @ParameterizedTest(name = "{0} 강사 채용 보고 시 모집 종료 선택 = {1}")
    @CsvSource({"ART, true", "MATH, false"})
    void hiresAfterMutualConsent(String subject, boolean closeJob) throws Exception {
        var owner = register("OWNER");
        var teacher = register("INSTRUCTOR");
        String academyId = approveAcademy(owner, operator());
        startSearching(teacher, subject);
        var job = openJob(owner, academyId, subject);
        checkPublicJob(owner, teacher, job, subject);

        var recommendation = acceptRecommendation(owner, teacher);
        String caseId = recommendation.get("id").asString();
        var appointment = scheduleInterview(owner, teacher, recommendation);
        discloseContacts(owner, teacher, caseId);
        recordAttendance(owner, teacher, caseId, appointment);
        confirmHiring(owner, teacher, recommendation, job, closeJob);
        teacher.exchange(get("/api/v1/public-jobs/{no}", job.get("publicNo").asLong()), closeJob ? 404 : 200);
    }

    /** 운영자가 신청서의 최신 버전으로 승인하고 원장이 이력 알림과 학원 상태를 확인한다. */
    private String approveAcademy(Browser owner, Browser operator) throws Exception {
        var school = owner.send(post("/api/v1/academies"), """
                {"name":"%s","alias":"본원","regionId":"4719010100","address":"예시로 1",
                 "contact":"054-111-2222","businessId":"000-00-00000",
                 "representativeName":"테스트","openedOn":"2020-01-01"}
                """.formatted(ACADEMY_NAME), 201);
        String id = school.get("id").asString();
        String path = "/api/v1/academies/" + id;
        var receipt = owner.send(post(path + "/verifications"), Map.of(
                "rowVersion", school.get("rowVersion"), "verificationVersion", school.get("verificationVersion")), 200);
        assertThat(receipt.get("verificationType").asString()).isEqualTo("INITIAL");
        assertThat(receipt.get("roundNo").asInt()).isOne();
        String reviewId = receipt.get("id").asString();
        String reviewPath = "/api/v1/admin/academy-verifications/" + reviewId;
        var review = operator.fetch(reviewPath);
        assertThat(review.at("/review/academyId").asString()).isEqualTo(id);
        operator.send(post(reviewPath + "/decide"), Map.of(
                "rowVersion", review.at("/review/rowVersion"), "academyVersion", review.get("academyVersion"),
                "decision", Map.of("status", "APPROVED", "checkBasicInfo", true, "checkBusiness", true,
                        "checkAuthority", true, "reason", "검수 완료")), 204);
        assertThat(owner.fetch(path).get("verificationStatus").asString()).isEqualTo("APPROVED");
        checkNotice(owner, "VERIFICATION_RESULT", "ACADEMY_VERIFICATIONS", reviewId);
        return id;
    }

    /** 연락처와 공개용 프로필을 구분해 저장하고 반환된 조건 버전과 수정 시각으로 구직을 시작한다. */
    private void startSearching(Browser teacher, String subject) throws Exception {
        var contact = teacher.fetch(CONTACT);
        teacher.send(patch(CONTACT), Map.of("infoVersion", contact.get("infoVersion"),
                "name", TEACHER_NAME, "phone", PHONE), 200);
        String path = "/api/v1/instructors/me";
        var profile = teacher.send(put(path + "/profile"), """
                {"conditionVersion":0,"updatedAt":null,"preferences":{
                  "teaching":[{"subjectCode":"%s","gradeCode":"ELEM_LOW"}],
                  "careerMonths":12,"regions":["4719000000"],"workTypes":["REGULAR"],
                  "slots":[{"weekday":2,"startMin":840,"endMin":1080}],
                  "termType":"LONG","startNegotiable":true,"minHourlyPay":29000,"extraDuties":["NONE"],
                  "adjustments":{"teaching":"REQUIRED","region":"REQUIRED","schedule":"REQUIRED",
                                 "pay":"NEGOTIABLE","duties":"REQUIRED"}}}
                """.formatted(subject), 200);
        var active = teacher.send(put(path + "/search-status"), Map.of("searchStatus", "SEARCHING",
                "conditionVersion", profile.get("conditionVersion"), "updatedAt", profile.get("updatedAt")), 200);
        assertThat(active.get("searchStatus").asString()).isEqualTo("SEARCHING");
    }

    /** 지역과 급여, 과목, 요일이 일치하는 공고를 작성하고 초안에서 받은 버전으로 모집한다. */
    private JsonNode openJob(Browser owner, String academy, String subject) throws Exception {
        var draft = owner.send(post(JOBS), """
                {"academyId":"%s","details":{
                  "title":"초등 수업","headcount":1,"closesAt":"%s","boardVisible":true,
                  "dutyNote":"기초 수업 지도","conditions":{
                    "subjects":["%s"],"grades":["ELEM_LOW"],"workType":"REGULAR","workRegionId":"4719010100",
                    "slots":[{"weekday":2,"startMin":900,"endMin":1020}],
                    "termType":"LONG","startNegotiable":true,"payUnit":"HOURLY","payMin":22000,"payMax":30000,
                    "minCareerMonths":0,"extraDuties":["NONE"],"adjustments":{"teaching":"REQUIRED",
                    "schedule":"REQUIRED","term":"NEGOTIABLE","pay":"REQUIRED","career":"NEGOTIABLE",
                    "duties":"REQUIRED"}}}}
                """.formatted(academy, clock.instant().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS), subject), 201);
        String path = JOBS + "/" + draft.get("id").asString();
        var job = owner.send(post(path + "/open"), Map.of("rowVersion", draft.get("rowVersion")), 200);
        assertThat(job.get("status").asString()).isEqualTo("OPEN");
        return job;
    }

    /** 같은 공개 번호로 강사만 상세 수업 조건을 받고, 양쪽 모두 학원과 내부 공고 번호를 볼 수 없다. */
    private void checkPublicJob(Browser owner, Browser teacher, JsonNode job, String subject) throws Exception {
        String path = "/api/v1/public-jobs/" + job.get("publicNo").asLong();
        var summary = owner.fetch(path);
        var detail = teacher.fetch(path);
        assertThat(summary.has("teaching")).isFalse();
        assertThat(detail.at("/teaching/grades/0").asString()).isEqualTo("ELEM_LOW");
        for (var view : List.of(summary, detail)) {
            assertThat(view.get("publicNo")).isEqualTo(job.get("publicNo"));
            assertThat(view.at("/subjects/0").asString()).isEqualTo(subject);
            assertThat(view.toString()).doesNotContain(ACADEMY_NAME, job.get("academyId").asString(),
                    job.get("id").asString(), "초등 수업", "예시로 1");
        }
    }

    /** 양측 추천 목록이 같은 회차를 가리키며 두 번째 희망 응답 이후에만 면접이 열리는지 검사한다. */
    private JsonNode acceptRecommendation(Browser owner, Browser teacher) throws Exception {
        var items = await().atMost(10, TimeUnit.SECONDS).until(
                () -> owner.fetch(RECOMMENDATIONS).get("items"), list -> !list.isEmpty());
        assertThat(items.size()).isOne();
        var offer = items.get(0);
        var candidates = teacher.fetch(RECOMMENDATIONS).get("items");
        assertThat(candidates.size()).isOne();
        assertThat(candidates.get(0).get("id")).isEqualTo(offer.get("id"));
        assertThat(candidates.get(0).get("roundId")).isEqualTo(offer.get("roundId"));

        String id = offer.get("id").asString();
        String path = RECOMMENDATIONS + "/" + id;
        for (var member : List.of(owner, teacher)) {
            checkNotice(member, "NEW_MATCH", "RECOMMENDATION", id);
            assertThat(member.fetch(path).toString()).doesNotContain(ACADEMY_NAME, TEACHER_NAME, PHONE);
        }
        var want = Map.of("roundId", offer.get("roundId"), "intent", "WANT");
        var first = owner.send(post(path + "/respond"), want, 200);
        assertThat(first.get("state").asString()).isEqualTo("RESPONDING");
        var second = teacher.send(post(path + "/respond"), want, 200);
        assertThat(second.get("state").asString()).isEqualTo("INTERVIEWING");
        return offer;
    }

    /** 강사가 조회한 가운데 후보를 선택하고 원장은 다시 읽은 선택과 회차로 일정을 확정한다. */
    private JsonNode scheduleInterview(Browser owner, Browser teacher, JsonNode offer) throws Exception {
        String path = INTERVIEWS + offer.get("id").asString();
        var summary = owner.fetch(path).get("summary");
        assertThat(summary.get("roundId")).isEqualTo(offer.get("roundId"));
        assertThat(summary.get("state").asString()).isEqualTo("SCHEDULING");
        var start = clock.instant().truncatedTo(ChronoUnit.HOURS).plus(2, ChronoUnit.HOURS);
        var slots = List.of(slot(start), slot(start.plusSeconds(1800)), slot(start.plusSeconds(3600)));
        var proposal = owner.send(post(path + "/slots"), Map.of("scheduleVersion", summary.get("scheduleVersion"),
                "slots", slots, "venue", VENUE), 201);

        var detail = teacher.fetch(path);
        assertThat(detail.has("venue")).isFalse();
        var schedule = detail.get("summary");
        assertThat(schedule.get("slots").size()).isEqualTo(3);
        var selected = schedule.get("slots").get(1);
        assertThat(selected.get("id")).isEqualTo(proposal.at("/slotIds/1"));
        teacher.send(post(path + "/select-slot"), Map.of("scheduleVersion", schedule.get("scheduleVersion"),
                "slotId", selected.get("id")), 200);
        var pending = owner.fetch(path).get("summary");
        assertThat(pending.get("selectedSlotId")).isEqualTo(selected.get("id"));
        var confirmed = owner.send(post(path + "/confirm"), Map.of("scheduleVersion", pending.get("scheduleVersion"),
                "slotId", pending.get("selectedSlotId")), 200);
        assertThat(confirmed.get("state").asString()).isEqualTo("CONFIRMED");
        assertThat(confirmed.get("selectedSlotId")).isEqualTo(selected.get("id"));
        return selected;
    }

    /** 시간을 기다리지 않고 시험할 수 있도록 정각 또는 30분에 시작하는 후보를 만든다. */
    private Map<String, Instant> slot(Instant start) {
        return Map.of("startAt", start, "endAt", start.plus(30, ChronoUnit.MINUTES));
    }

    /** 한 사람만 동의한 동안에는 양측 모두 거절되고, 두 번째 동의 이후에만 상대 정보를 볼 수 있다. */
    private void discloseContacts(Browser owner, Browser teacher, String caseId) throws Exception {
        String path = INTERVIEWS + caseId + "/disclosure";
        String read = path + "/counterpart";
        owner.exchange(get(read), 404);
        var first = owner.send(post(path + "/consent"),
                Map.of("agree", true, "preview", owner.fetch(path).get("preview")), 200);
        assertThat(first.get("bothConsented").asBoolean()).isFalse();
        owner.exchange(get(read), 404);
        teacher.exchange(get(read), 404);

        var second = teacher.send(post(path + "/consent"),
                Map.of("agree", true, "preview", teacher.fetch(path).get("preview")), 200);
        assertThat(second.get("bothConsented").asBoolean()).isTrue();
        var instructor = owner.fetch(read);
        assertThat(instructor.get("name").asString()).isEqualTo(TEACHER_NAME);
        assertThat(instructor.get("phone").asString()).isEqualTo(PHONE);
        var school = teacher.fetch(read);
        assertThat(school.get("academyName").asString()).isEqualTo(ACADEMY_NAME);
        assertThat(school.get("venue").asString()).isEqualTo(VENUE);
    }

    /** 면접 종료 전에는 기록이 거절된다. 시계만 옮긴 뒤 만료된 웹 접근 쿠키를 실제 경로로 갱신한다. */
    private void recordAttendance(Browser owner, Browser teacher, String caseId, JsonNode selected) throws Exception {
        String path = INTERVIEWS + caseId;
        var summary = owner.fetch(path).get("summary");
        var attendance = Map.of("scheduleVersion", summary.get("scheduleVersion"),
                "slotId", summary.get("selectedSlotId"), "status", "HELD");
        owner.send(post(path + "/attendance"), attendance, 409);

        doReturn(Instant.parse(selected.get("endAt").asString())).when(clock).instant();
        for (var browser : List.of(owner, teacher)) {
            var expired = browser.exchange(get("/api/v1/auth/me"), 401);
            assertThat(expired.get("code").asString()).isEqualTo("AUTH_ACCESS_EXPIRED");
            browser.send(post("/api/v1/auth/refresh"), null, 200);
        }
        var held = owner.send(post(path + "/attendance"), attendance, 200);
        assertThat(held.get("status").asString()).isEqualTo("HELD");
    }

    /** 원장만 받는 연결 공고와 최신 버전을 사용한다. 모집 종료 선택과 강사의 채용 확인은 따로 검증한다. */
    private void confirmHiring(Browser owner, Browser teacher, JsonNode offer, JsonNode job, boolean closeJob)
            throws Exception {
        String caseId = offer.get("id").asString();
        String path = INTERVIEWS + caseId + "/hiring-result";
        var pending = owner.fetch(path);
        assertThat(pending.get("status").asString()).isEqualTo("PENDING");
        assertThat(pending.get("jobRequestId")).isEqualTo(job.get("id"));
        assertThat(pending.get("roundId")).isEqualTo(offer.get("roundId"));
        String jobPath = JOBS + "/" + pending.get("jobRequestId").asString();
        var current = owner.fetch(jobPath);
        assertThat(current.get("status").asString()).isEqualTo("OPEN");
        var report = closeJob
                ? Map.of("outcome", "HIRED", "closeJob", true, "jobVersion", current.get("rowVersion"))
                : Map.of("outcome", "HIRED", "closeJob", false);
        var reported = owner.send(post(path), report, 200);
        assertThat(reported.get("status").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(owner.fetch(jobPath).get("status").asString()).isEqualTo(closeJob ? "CLOSED" : "OPEN");

        checkNotice(teacher, "HIRING_CONFIRM_REQUEST", "HIRING_RESULT", caseId);
        var request = teacher.fetch(path);
        assertThat(request.has("jobRequestId")).isFalse();
        assertThat(request.get("status").asString()).isEqualTo("AWAITING_CONFIRMATION");
        var accepted = teacher.send(post(INTERVIEWS + caseId + "/hiring-response"), Map.of("answer", "CONFIRM"), 200);
        assertThat(accepted.get("status").asString()).isEqualTo("HIRED");
        assertThat(accepted.has("jobRequestId")).isFalse();
        checkNotice(owner, "HIRING_CONFIRMED", "HIRING_RESULT", caseId);
        assertThat(owner.fetch(path).get("status").asString()).isEqualTo("HIRED");
        assertThat(teacher.fetch(path).get("status").asString()).isEqualTo("HIRED");
        assertThat(owner.fetch(jobPath).get("status").asString()).isEqualTo(closeJob ? "CLOSED" : "OPEN");
    }

    /** 수신자의 알림함에 한 건만 도착하고 읽기 응답이 해당 화면과 실제 처리 대상에 연결되는지 확인한다. */
    private void checkNotice(Browser browser, String kind, String screen, String resourceId) throws Exception {
        var items = browser.fetch("/api/v1/notifications?size=50").get("items");
        var notices = items.values().stream().filter(item -> kind.equals(item.get("kind").asString())).toList();
        assertThat(notices).as("수신 알림 %s", kind).hasSize(1);
        String id = notices.getFirst().get("id").asString();
        var read = browser.send(post("/api/v1/notifications/{id}/read", id), null, 200);
        assertThat(read.at("/destination/screen").asString()).isEqualTo(screen);
        assertThat(read.at("/destination/resourceId").asString()).isEqualTo(resourceId);
    }
}
