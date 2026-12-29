package baton.batonback.matching;

import baton.batonback.matching.application.port.CandidateHandles;
import baton.batonback.matching.application.query.OperatorCandidateQuery;
import baton.batonback.platform.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 공고별 익명 범위와 자동·운영자 공통 판정을 실제 PostgreSQL과 Redis에서 확인한다. */
class OperatorCandidateTests extends RecommendationSupport {

    @Autowired private OperatorCandidateQuery query;
    @Autowired private CandidateHandles handles;
    @Autowired private StringRedisTemplate redis;
    private CurrentUser operator;
    private String token;

    /** 타 운영자 번호를 다시 사용할 수 없는지 검사할 로그인이다. */
    @BeforeEach
    void signIn() {
        operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
        token = bearer(operator.id());
    }

    /** 응답 기한은 공고 마감 이전이며 개인정보와 자유 입력 문구를 되돌리지 않는다. */
    @Test
    void comparesWithoutCreatingMatch() throws Exception {
        var closing = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        db.update("update job_request set closes_at=? where id=?", java.sql.Timestamp.from(closing), job);
        var page = read(job, "", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].grade").value("EXACT"))
                .andExpect(jsonPath("$.items[0].expectedExpiresAt").value(closing.toString()))
                .andExpect(jsonPath("$.items[0].recommendable").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var handle = codec.readTree(page).get("items").get(0).get("candidateId").asString();
        var detail = read(job, "/" + handle, token).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.candidateId").value(handle))
                .andExpect(jsonPath("$.offer.payMax").value(30000))
                .andExpect(jsonPath("$.preference.adjustments.pay").value("NEGOTIABLE"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(page + detail).doesNotContain(teacher.toString(), owner.id().toString(), academy.toString(),
                "은하", "054-111-2222", "비공개 소개", "수채화", "accountId", "instructorId");
        assertThat(db.queryForObject("select count(*) from audit_event where target_id=? and actor_id=?",
                Integer.class, job, operator.id())).isEqualTo(2);
        assertThat(db.queryForObject("select count(*) from match_case where job_request_id=?", Integer.class, job)).isZero();
        assertThat(db.queryForObject("select count(*) from notification where recipient_id=?", Integer.class, teacher))
                .isZero();
    }

    /** 급여 협의와 필수 시간 불일치를 구분하고 기존 자동 선별은 계속 필수 충돌을 제외한다. */
    @Test
    void showsBlockingConditionsButDoesNotAutoRecommend() throws Exception {
        db.update("update instructor_profile set min_hourly_pay=33000 where account_id=?", teacher);
        read(job, "", token).andExpect(jsonPath("$.items[0].grade").value("PAY_NEAR"));
        db.update("update instructor_slot set weekday=5 where instructor_id=?", teacher);
        var row = query.list(operator, job, null, 10).items().getFirst();
        assertThat(row.recommendable()).isFalse();
        assertThat(row.grade()).isNull();
        assertThat(row.expectedExpiresAt()).isNull();
        read(job, "/" + row.candidateId(), token)
                .andExpect(jsonPath("$.summary.differences[0].reason").value("NO_COMMON_TIME"))
                .andExpect(jsonPath("$.summary.differences[0].blocking").value(true));
        assertThat(selection.page(job, null, 10).candidates()).isEmpty();
    }

    /** 운영자와 공고에 귀속된 임시 후보 ID는 회원 번호 대신 커서에도 쓰이며 15분 후 만료된다. */
    @Test
    void bindsHandleToViewerAndJob() throws Exception {
        var handle = query.list(operator, job, null, 10).items().getFirst().candidateId();
        var key = "baton:matching:candidate:" + operator.id() + ":" + job + ":" + handle;
        assertThat(redis.getExpire(key)).isBetween(1L, 900L);
        read(job, "/" + teacher, token).andExpect(status().isNotFound());
        read(job, "/" + handle, bearer(member("OPERATOR"))).andExpect(status().isNotFound());
        read(open(), "/" + handle, token).andExpect(status().isNotFound());
        read(job, "", bearer(owner.id())).andExpect(status().isForbidden());
        read(job, "/" + handle, bearer(teacher)).andExpect(status().isForbidden());
        redis.delete(key);
        read(job, "/" + handle, token).andExpect(status().isNotFound());
        read(job, "?cursor=" + handle, token).andExpect(status().isBadRequest());
        read(job, "?size=51", token).andExpect(status().isBadRequest());
    }

    /** 목록을 연 뒤 자격이 사라진 경우에도 상세로 우회할 수 없다. */
    @Test
    void checksEligibilityOnEveryView() throws Exception {
        var handle = query.list(operator, job, null, 10).items().getFirst().candidateId();
        db.update("update instructor_subject_grade set subject_code='MATH' where instructor_id=?", teacher);
        read(job, "/" + handle, token).andExpect(status().isNotFound());
        db.update("update instructor_subject_grade set subject_code='ART' where instructor_id=?", teacher);
        profiles.exclude(instructor(), "은하 미술", "4719000000", null);
        read(job, "", token).andExpect(jsonPath("$.items.length()").value(0));
        read(job, "/" + handle, token).andExpect(status().isNotFound());
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        read(job, "", token).andExpect(status().isNotFound());
        db.update("update job_request set closes_at=now() where id=?", job);
        read(job, "", token).andExpect(status().isNotFound());
    }

    /** 첫 검색 대상이 정지되더라도 이후 유효한 후보가 빠지거나 반복되지 않는다. */
    @Test
    void continuesAfterHiddenRowsUsingAnonymousCursor() {
        searching(30000);
        searching(31000);
        searching(32000);
        var suspended = selection.page(job, null, 1).next();
        db.update("update account set status='SUSPENDED' where id=?", suspended);
        var seen = new HashSet<UUID>();
        UUID cursor = null;
        do {
            var page = query.list(operator, job, cursor, 1);
            var handle = page.items().getFirst().candidateId();
            assertThat(seen.add(handles.resolve(operator.id(), job, handle).orElseThrow())).isTrue();
            if (page.nextCursor() == null) break;
            assertThat(page.nextCursor()).isEqualTo(handle.toString());
            cursor = handle;
        } while (seen.size() <= teachers.size());
        assertThat(seen).hasSize(3).doesNotContain(suspended);
    }

    /** 권한을 포함하는 실제 HTTP 경로를 사용한다. */
    private ResultActions read(UUID id, String suffix, String authorization) throws Exception {
        return mvc.perform(get("/api/v1/admin/job-requests/" + id + "/candidates" + suffix)
                .header("Authorization", authorization));
    }
}
