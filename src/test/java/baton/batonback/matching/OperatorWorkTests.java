package baton.batonback.matching;

import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.application.query.WorkType;
import baton.batonback.matching.domain.matchcase.Hiring.Answer;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.Hiring.Resolution;
import baton.batonback.safety.domain.Review;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 다른 테스트의 미처리 업무가 없는 전용 컨텍스트에서 여섯 원본의 결과와 처리 후 변화를 검증한다. */
@TestPropertySource(properties = "baton.matching.response-period=PT48H")
class OperatorWorkTests extends SanctionSupport {
    private static final String PATH = "/api/v1/admin/work-items";
    @Autowired private HiringDecisions hiringDecisions;
    private String token;

    /** 운영자도 일반 로그인과 같은 토큰 검사를 통과한다. */
    @BeforeEach
    void login() {
        token = bearer(operator.id());
    }

    /** 안건을 읽기 전에 인증, 운영자 역할, 커서와 검색 조건을 검사한다. */
    @Test
    void restrictsAccessAndValidatesQuery() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        for (var member : Set.of(owner.id(), teacher)) {
            mvc.perform(get(PATH).header("Authorization", bearer(member))).andExpect(status().isForbidden());
        }
        for (String query : Set.of("type=SECRET", "cursor=invalid", "size=0", "size=51", "urgent=unknown")) {
            mvc.perform(get(PATH + "?" + query).header("Authorization", token)).andExpect(status().isBadRequest());
        }
    }

    /** 대기 중인 여섯 원본의 상세 대상과 긴급도를 비교하고 실제 상태 전이 후 다시 조회한다. */
    @Test
    void combinesPendingWorkAndRemovesCompletedTasks() throws Exception {
        assertThat(page("").get("totalCount").asInt()).isZero();
        UUID waiting = open();
        UUID delayed = match(open());
        db.update("update progress_event set occurred_at=now()-interval '2 days' where case_id=?", delayed);
        var report = submit(owner);
        held();
        // 면접 진행을 기록하면 모집 중인 기존 공고도 추천 대기로 돌아간다.
        assertThat(page("type=RECOMMENDATION_WAITING").get("totalCount").asInt()).isEqualTo(2);
        reports.report(owner, id, hire(true));
        hiringDecisions.respond(instructor(), id, Answer.DISPUTE);
        var verification = pendingVerification();
        var failed = failures(1);

        assertMixedPages(Set.of(waiting, delayed, report, id, verification, failed));
        assertFilters(verification, report, waiting);

        review.start(operator, report, 0);
        assertThat(page("type=REPORT").get("totalCount").asInt()).isOne();
        review.resolve(operator, report, 1, decision(Review.Action.NONE));
        hiringDecisions.resolve(operator, id, new Resolution(Outcome.HIRED, "양측에 확인한 채용 결과"));
        proposals.propose(owner, delayed, 1, times, VENUE);
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        db.update("""
                update verification_case set status='REJECTED', reviewed_by=?, reviewed_at=now(), reason='자료 미비'
                where id=?
                """, operator.id(), verification);
        db.update("update notification_delivery set delivery_state='PENDING' where id=?", failed);
        var empty = page("");
        assertThat(empty.get("totalCount").asInt()).isZero();
        assertThat(empty.get("items").size()).isZero();
        assertThat(empty.get("nextCursor").isNull()).isTrue();
    }

    /** 첫 페이지의 크기와 관계없이 전체 집계가 맞고 세 페이지 사이에 중복이나 누락이 없다. */
    private void assertMixedPages(Set<UUID> expected) throws Exception {
        assertThat(page("type=EMAIL_FAILURE").at("/items/0/errorCode").asString()).isEqualTo("UNCLASSIFIED");
        var first = page("size=2");
        assertThat(first.get("totalCount").asInt()).isEqualTo(6);
        assertThat(first.get("urgentCount").asInt()).isEqualTo(3);
        for (var type : WorkType.values()) {
            var counts = first.get("countsByType").get(type.name());
            assertThat(counts.get("totalCount").asInt()).as(type.name()).isOne();
            assertThat(counts.get("urgentCount").asInt()).isEqualTo(switch (type) {
                case SCHEDULE_DELAYED, VERIFICATION, EMAIL_FAILURE -> 1;
                default -> 0;
            });
        }
        var seen = new HashSet<String>();
        JsonNode current = first;
        for (int i = 0; i < 3; i++) {
            assertThat(current.get("totalCount").asInt()).isEqualTo(6);
            assertThat(current.get("items").size()).isEqualTo(2);
            for (var row : current.get("items")) {
                assertThat(seen.add(row.get("id").asString())).isTrue();
                assertThat(row.get("urgent").asBoolean()).isEqualTo(seen.size() <= 3);
            }
            if (i < 2) current = page("size=2&cursor=" + current.get("nextCursor").asString());
        }
        assertThat(current.get("nextCursor").isNull()).isTrue();
        assertThat(seen).containsExactlyInAnyOrderElementsOf(expected.stream().map(UUID::toString).toList());
    }

    /** 공개 번호와 업무명, 상세 식별자로 검색하고 긴급도와 유형을 함께 검증한다. */
    private void assertFilters(UUID verification, UUID report, UUID waiting) throws Exception {
        assertThat(page("urgent=true").get("totalCount").asInt()).isEqualTo(3);
        assertThat(page("urgent=false").get("urgentCount").asInt()).isZero();
        var matchNo = db.queryForObject("select match_no from match_case where id=?", Integer.class, id);
        assertThat(page("type=HIRING_DISPUTE&q=" + matchNo).at("/items/0/id").asString()).isEqualTo(id.toString());
        assertThat(page("q=신고").get("totalCount").asInt()).isOne();
        assertThat(page("q=불쾌한").get("totalCount").asInt()).isZero();
        assertThat(page("type=VERIFICATION&q=" + verification).at("/items/0/destination").asString())
                .isEqualTo("VERIFICATION_DETAIL");
        var number = page("type=REPORT").at("/items/0/number").asString();
        assertThat(page("q=" + number.toLowerCase(java.util.Locale.ROOT)).at("/items/0/id").asString())
                .isEqualTo(report.toString());
        assertThat(page("type=REPORT&urgent=true").get("totalCount").asInt()).isZero();
        var jobNo = db.queryForObject("select public_no from job_request where id=?", Integer.class, waiting);
        assertThat(page("type=RECOMMENDATION_WAITING&q=" + jobNo).at("/items/0/id").asString())
                .isEqualTo(waiting.toString());
    }

    /** 내부 조회 단위 100건보다 많은 결과도 첫 페이지부터 정확히 집계한다. */
    @Test
    void countsBeyondFirstBatchWithoutReturningRecipients() throws Exception {
        var known = failures(101);
        db.update("update notification_delivery set last_error_code='SMTP_REJECTED' where id=?", known);
        assertThat(page("q=" + known).at("/items/0/errorCode").asString()).isEqualTo("SMTP_REJECTED");
        var result = page("type=EMAIL_FAILURE&size=1");
        assertThat(result.get("totalCount").asInt()).isEqualTo(101);
        assertThat(result.at("/countsByType/EMAIL_FAILURE/urgentCount").asInt()).isEqualTo(101);
        assertThat(result.get("items").size()).isOne();
        assertThat(result.at("/items/0/destination").asString()).isEqualTo("FAILED_EMAILS");
        db.update("""
                update notification_delivery set delivery_state='PENDING'
                where notification_id in (select id from notification where recipient_id=?)
                """, operator.id());
    }

    /** 실제 보안 필터를 거친 응답에 신원과 내부 기록이 없는지 모든 페이지에서 검사한다. */
    private JsonNode page(String query) throws Exception {
        var content = mvc.perform(get(PATH + "?" + query).header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(content).doesNotContain(owner.id().toString(), teacher.toString(), operator.id().toString(),
                academy.toString(), ADDRESS, VENUE, "은하미술", "불쾌한 연락", "비공개", "raw-error", "@example.invalid");
        return codec.readTree(content);
    }

    /** 별도 학원의 검수 건을 등록해 승인된 학원의 추천 업무와 구분한다. */
    private UUID pendingVerification() {
        var pending = academies.create(owner, new AcademyDetails(null,
                "대기학원", "4719010100", null, "054-111-2222", null, null, null)).id();
        var verification = UUID.randomUUID();
        db.update("""
                insert into verification_case(id,academy_id,kind,root_case_id,round_no,subject_version,
                    submitted_snapshot,status,submitted_at,verification_type)
                values (?,?,'ACADEMY',?,1,1,'{}','PENDING',now()-interval '25 hours','INITIAL')
                """, verification, pending, verification);
        return verification;
    }

    /** 같은 시각에 실패한 PUSH와 EMAIL 중 EMAIL만 조회되어야 한다. */
    private UUID failures(int count) {
        db.update("""
                with inserted as (
                    insert into notification(id,recipient_id,event_key,kind,created_at)
                    select gen_random_uuid(), ?, gen_random_uuid()::text,'SLOT_SELECT_REQUEST',now()
                    from generate_series(1,?) returning id
                )
                insert into notification_delivery(id,notification_id,channel,delivery_state,
                    attempt_count,last_error_code,created_at,updated_at)
                select gen_random_uuid(),id,channel,'FAILED',4,'raw-error',now()-interval '2 hours',now()-interval '2 hours'
                from inserted cross join (values ('EMAIL'),('PUSH')) c(channel)
                """, operator.id(), count);
        return db.queryForObject("""
                select d.id from notification_delivery d join notification n on n.id=d.notification_id
                where n.recipient_id=? and d.channel='EMAIL' and d.delivery_state='FAILED' limit 1
                """, UUID.class, operator.id());
    }
}
