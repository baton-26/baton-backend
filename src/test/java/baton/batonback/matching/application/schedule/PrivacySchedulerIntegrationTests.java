package baton.batonback.matching.application.schedule;

import baton.batonback.AuthenticatedApiSupport;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 PostgreSQL에서 과거 탈퇴 데이터의 일괄 파기와 잠금 충돌 시 운영자 알림을 확인한다. */
@TestPropertySource(properties = "baton.privacy.cron=-")
@ExtendWith(OutputCaptureExtension.class)
class PrivacySchedulerIntegrationTests extends AuthenticatedApiSupport {

    @Autowired private PrivacyScheduler scheduler;
    @Autowired private DataSource dataSource;

    /** 삭제 기능 도입 전처럼 원문과 탈퇴 시각만 남은 계정을 준비한다. */
    private List<UUID> legacy(int count) {
        return db.queryForList("""
                insert into account(id, role, status, name, info_version, created_at, updated_at, withdrawn_at)
                select gen_random_uuid(), 'INSTRUCTOR', 'WITHDRAWN', '파기대상', 1, now(), now(), now()
                from generate_series(1, ?) returning id
                """, UUID.class, count);
    }

    /** 10명 제한을 넘는 마지막 묶음까지 처리하고 다시 시작해도 파기를 반복하지 않는다. */
    @Test
    void processesAllBatchesOnlyAtStartup(CapturedOutput output) {
        var ids = legacy(23);
        // 테스트 컨텍스트를 띄울 때 발생한 실제 기동 로그는 이번 일일 실행과 분리한다.
        int dailyStart = output.getAll().length();
        scheduler.expireDaily();
        assertThat(output.getAll().substring(dailyStart)).doesNotContain("job=withdrawals");
        scheduler.eraseWithdrawals();
        assertThat(output.getAll()).containsPattern("성공 job=withdrawals .*processed=23");
        int nextStart = output.getAll().length();
        scheduler.eraseWithdrawals();
        assertThat(output.getAll().substring(nextStart)).containsPattern("성공 job=withdrawals .*processed=0");
        for (UUID id : ids) {
            assertThat(db.queryForObject("""
                    select erased_at is not null and name is null and info_version=2 from account where id=?
                    """, Boolean.class, id)).isTrue();
        }
    }

    /** 잠긴 건은 대기 상태로 보존하고 다른 회원은 커밋한다. 실패한 한 작업당 운영자별 알림은 한 건이다. */
    @Test
    void alertsOnlyActiveOperatorsWhenLockedRowsRemain(CapturedOutput output) throws Exception {
        var operator = member("OPERATOR");
        var other = member("OPERATOR");
        var suspended = member("OPERATOR");
        var owner = member("OWNER");
        var instructor = member("INSTRUCTOR");
        db.update("update account set status='SUSPENDED' where id=?", suspended);
        var ids = legacy(2);
        var locked = ids.getFirst();
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("select id from account where id=? for update")) {
                lock.setObject(1, locked);
                lock.executeQuery().close();
                scheduler.eraseWithdrawals();
            } finally {
                connection.rollback();
            }
        }
        assertThat(output.getAll()).containsPattern("실패 job=withdrawals .*processed=1")
                .doesNotContain(locked.toString(), "파기대상");
        assertThat(db.queryForObject("select erased_at is null from account where id=?", Boolean.class, locked))
                .isTrue();
        assertThat(db.queryForObject("select erased_at is not null from account where id=?",
                Boolean.class, ids.getLast())).isTrue();
        String token = bearer(operator);
        mvc.perform(get("/api/v1/notifications").param("filter", "ACCOUNT").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("PRIVACY_CLEANUP_FAILED"))
                .andExpect(jsonPath("$.items[0].title").value("개인정보 정리에 실패했어요"))
                .andExpect(jsonPath("$.items[0].summary", containsString("미처리 탈퇴 회원 점검")));
        verifyPersonalRead(token, bearer(other), locked);
        scheduler.eraseWithdrawals();
        assertThat(output.getAll()).containsPattern("성공 job=withdrawals .*processed=1");
        assertThat(alerts(operator)).isOne();
        assertThat(alerts(other)).isOne();
        assertThat(alerts(suspended)).isZero();
        assertThat(alerts(owner)).isZero();
        assertThat(alerts(instructor)).isZero();
        assertThat(db.queryForObject("""
                select count(*) from notification_delivery d join notification n on n.id=d.notification_id
                where n.kind='PRIVACY_CLEANUP_FAILED'
                """, Integer.class)).isZero();
    }

    /** 실제 파기 실패 알림은 한 운영자가 확인해도 다른 운영자에게 미읽음으로 남는다. */
    private void verifyPersonalRead(String token, String otherToken, UUID locked) throws Exception {
        String path = "/api/v1/notifications";
        String unread = path + "/unread-count?scope=PRIVACY_CLEANUP";
        String list = path + "?scope=PRIVACY_CLEANUP&filter=UNREAD";
        String json = mvc.perform(get(list).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(json).doesNotContain("파기대상", locked.toString(), "withdrawals", "eventKey", "Exception");
        String id = JsonPath.read(json, "$.items[0].id");
        mvc.perform(get(unread).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(1));
        mvc.perform(post(path + "/{id}/read", id).header("Authorization", otherToken))
                .andExpect(status().isNotFound());
        mvc.perform(post(path + "/{id}/read", id).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.readAt").isNotEmpty())
                .andExpect(jsonPath("$.destination").hasJsonPath()).andExpect(jsonPath("$.destination").isEmpty());
        mvc.perform(get(list).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(unread).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(0));
        mvc.perform(get(unread).header("Authorization", otherToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(1));
        assertThat(db.queryForObject("select erased_at is null from account where id=?", Boolean.class, locked))
                .isTrue();
    }

    /** 운영 장애 알림에 회원·공고·신고의 세부 식별자가 연결되지 않았는지 함께 확인한다. */
    private int alerts(UUID recipient) {
        return db.queryForObject("""
                select count(*) from notification where recipient_id=? and kind='PRIVACY_CLEANUP_FAILED'
                    and num_nonnulls(case_id, job_request_id, verification_id, report_id)=0
                """, Integer.class, recipient);
    }
}
