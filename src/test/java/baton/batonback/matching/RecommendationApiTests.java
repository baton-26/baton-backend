package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.query.RecommendationQuery;
import baton.batonback.matching.application.query.RecommendationResult.Summary;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 로그인 필터부터 PostgreSQL의 회차 사본까지 연결해 익명 공개 범위를 확인한다. */
class RecommendationApiTests extends RecommendationSupport {

    private static final String PATH = "/api/v1/recommendations";

    @Autowired private RecommendationBatch batch;
    @Autowired private RecommendationQuery query;

    /** 본인 의사만 보이고, 연락처 및 상대 식별자는 본문 전체에 없어야 한다. */
    @Test
    void readsOnlyMyDecisionAndAnonymousConditions() throws Exception {
        var id = recommend();
        db.update("update match_round set owner_intent='WANT', owner_intent_at=now() where case_id=?", id);
        var ownerToken = bearer(owner.id());
        var teacherToken = bearer(teacher);
        for (String token : new String[]{ownerToken, teacherToken}) {
            var response = request(token, PATH + "/" + id).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(jsonPath("$.summary.id").value(id.toString()))
                    .andExpect(jsonPath("$.summary.grade").value("EXACT"))
                    .andExpect(jsonPath("$.summary.workRegionId").value("4719010100"))
                    .andExpect(jsonPath("$.summary.matched.length()").value(8))
                    .andExpect(jsonPath("$.summary.adjustments").isEmpty())
                    .andExpect(jsonPath("$.job.payUnit").value("HOURLY"))
                    .andExpect(jsonPath("$.instructor.minimumPay").value(29000))
                    .andExpect(jsonPath("$.instructor.teaching[0].subject").value("ART"));
            var detail = content(response);
            var list = content(request(token, PATH).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(id.toString())));
            for (String body : new String[]{detail, list}) {
                assertThat(body).doesNotContain("ownerIntent", "instructorIntent", "snapshot", "closeReason",
                        "instructorId", "ownerId", "academyId", "address", "phone", "email", "contact",
                        owner.id().toString(), teacher.toString(), academy.toString(), job.toString(),
                        "은하미술", "054-111-2222", "0541112222", "비공개 소개");
                if (token.equals(ownerToken)) assertThat(body).contains("\"myIntent\":\"WANT\"");
                else assertThat(body).contains("\"myIntent\":null").doesNotContain("WANT");
            }
        }
        assertThat(db.queryForObject("select count(*) from progress_event where case_id=?", Integer.class, id)).isOne();
    }

    /** 제3자의 실제 매칭과 없는 매칭은 동일한 오류로 감춘다. */
    @Test
    void deniesOtherAccountsAndInvalidCursors() throws Exception {
        var id = recommend();
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        request(bearer(member("OPERATOR")), PATH).andExpect(status().isForbidden());
        for (var role : new String[]{"INSTRUCTOR", "OWNER"}) {
            String token = bearer(member(role));
            request(token, PATH).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
            for (var target : new UUID[]{id, UUID.randomUUID()}) {
                request(token, PATH + "/" + target).andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
            }
            UUID cursor = query.list(owner, null, 10).items().getFirst().roundId();
            request(token, PATH + "?cursor=" + cursor).andExpect(status().isBadRequest());
        }
        var token = bearer(owner.id());
        request(token, PATH + "?size=0").andExpect(status().isBadRequest());
        request(token, PATH + "?size=51").andExpect(status().isBadRequest());
        request(token, PATH + "?cursor=wrong").andExpect(status().isBadRequest());
        request(token, PATH + "?cursor=" + UUID.randomUUID()).andExpect(status().isBadRequest());
    }

    /** 최초 추천의 차이를 확인하고 재응답 때 이전 사본과 현재 조건을 구분한다. */
    @Test
    void keepsOriginalSnapshotAndShowsPayDifference() throws Exception {
        var profile = profiles.get(instructor());
        var newer = profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(),
                conditions(32500L), null, null);
        var id = recommend();
        request(bearer(owner.id()), PATH + "/" + id).andExpect(status().isOk())
                .andExpect(jsonPath("$.instructor.minimumPay").value(32500))
                .andExpect(jsonPath("$.summary.grade").value("PAY_NEAR"))
                .andExpect(jsonPath("$.summary.adjustments[0].field").value("PAY"))
                .andExpect(jsonPath("$.summary.adjustments[0].reasons[0]").value("PAY_WITHIN_TEN_PERCENT"));
        var preview = profiles.preview(instructor(), newer.conditionVersion(), newer.updatedAt(), conditions(22000L), null, null);
        profiles.save(instructor(), newer.conditionVersion(), newer.updatedAt(), conditions(22000L), null, null,
                preview.impact().confirmation());
        request(bearer(owner.id()), PATH + "/" + id).andExpect(status().isOk())
                .andExpect(jsonPath("$.instructor.minimumPay").value(22000))
                .andExpect(jsonPath("$.summary.grade").value("EXACT"))
                .andExpect(jsonPath("$.change.changedSide").value("INSTRUCTOR"))
                .andExpect(jsonPath("$.change.before.instructor.minimumPay").value(32500))
                .andExpect(jsonPath("$.change.after.instructor.minimumPay").value(22000));
    }

    /** 동점 순서를 고정하고 직전 페이지의 마지막 회차가 사라져도 다음 항목을 건너뛰지 않는다. */
    @Test
    void usesStableCursorAndGlobalOrder() throws Exception {
        searching(29000);
        searching(32000);
        searching(35000);
        assertThat(batch.fill(job)).isEqualTo(4);
        var all = query.list(owner, null, 10).items();
        assertThat(all).extracting(item -> item.grade().name()).containsExactly("EXACT", "EXACT", "PAY_NEAR", "CHECK_NEEDED");
        var first = query.list(owner, null, 2);
        assertThat(first.items()).containsExactlyElementsOf(all.subList(0, 2));
        var last = all.get(1);
        db.update("update match_round set closed_at=now(), outcome='NOT_MATCHED' where id=?", last.roundId());
        db.update("update match_case set state='CLOSED', closed_at=now(), close_reason='NOT_MATCHED' where id=?", last.id());
        request(bearer(owner.id()), PATH + "?size=2&cursor=" + first.nextCursor())
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].grade").value("PAY_NEAR"))
                .andExpect(jsonPath("$.items[1].grade").value("CHECK_NEEDED"))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        assertThat(query.list(owner, UUID.fromString(first.nextCursor()), 2).items()).extracting(Summary::id)
                .containsExactly(all.get(2).id(), all.get(3).id());
    }

    /** 추천 시점 후에 생긴 양방향 차단, 정지, 학원 제외와 무응답 만료를 다시 확인한다. */
    @Test
    void hidesNewRestrictionsAndExpiredRoundsWithoutChangingState() throws Exception {
        var id = recommend();
        var token = bearer(owner.id());
        var block = UUID.randomUUID();
        db.update("insert into account_block (id, blocker_id, blocked_id, started_at) values (?, ?, ?, now())",
                block, teacher, owner.id());
        hidden(token, id);
        hidden(bearer(teacher), id);
        db.update("update account_block set ended_at=now() where id=?", block);
        db.update("update account set status='SUSPENDED' where id=?", teacher);
        hidden(token, id);
        db.update("update account set status='ACTIVE' where id=?", teacher);
        request(token, PATH + "/" + id).andExpect(status().isOk());
        db.update("update match_round set sent_at=now()-interval '1 hour', expires_at=now() where case_id=?", id);
        hidden(token, id);
        assertThat(db.queryForObject("select state from match_case where id=?", String.class, id)).isEqualTo("RESPONDING");
        db.update("update match_round set expires_at=now()+interval '1 hour' where case_id=?", id);
        profiles.exclude(instructor(), "은하미술", "4719000000", null);
        hidden(token, id);
    }

    /** 실제 기본 페이지 크기 경계를 넘겨 읽어도 누락이나 반복이 없다. */
    @Test
    void defaultPageContainsTenDistinctRecommendations() throws Exception {
        recommend();
        for (int i = 0; i < 10; i++) assertThat(batch.fill(open())).isOne();
        var token = bearer(teacher);
        var first = query.list(instructor(), null, 10);
        assertThat(first.items()).extracting(Summary::id).doesNotHaveDuplicates();
        request(token, PATH).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(10))
                .andExpect(jsonPath("$.nextCursor").value(first.nextCursor()));
        var last = query.list(instructor(), UUID.fromString(first.nextCursor()), 10);
        assertThat(last.items()).hasSize(1);
        assertThat(first.items()).extracting(Summary::id).doesNotContain(last.items().getFirst().id());
        assertThat(last.nextCursor()).isNull();
    }

    /** 모집이 중지되어도 먼저 보낸 추천은 기한 전까지 볼 수 있다. */
    @Test
    void preservesExistingRoundsWhileRecruitmentIsPaused() throws Exception {
        var id = recommend();
        db.update("update job_request set status='PAUSED' where id=?", job);
        db.update("update instructor_profile set search_status='PAUSED' where account_id=?", teacher);
        request(bearer(teacher), PATH + "/" + id).andExpect(status().isOk());
        assertThat(batch.fill(job)).isZero();
    }

    /** 허용되지 않은 건은 목록과 상세에서 동일하게 가린다. */
    private void hidden(String token, UUID id) throws Exception {
        request(token, PATH).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        request(token, PATH + "/" + id).andExpect(status().isNotFound());
    }

    /** 시험용 매칭을 한 건 만들고 DB에 저장된 참조를 반환한다. */
    private UUID recommend() {
        assertThat(batch.fill(job)).isOne();
        return db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
    }

    /** 앱과 같은 Bearer 인증 경로를 사용한다. */
    private ResultActions request(String token, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", token));
    }

    /** 한글을 포함한 비공개 값이 응답에 섞였는지 검사한다. */
    private String content(ResultActions response) throws Exception {
        return response.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
