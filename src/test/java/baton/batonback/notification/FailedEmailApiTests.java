package baton.batonback.notification;

import java.sql.Timestamp;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 인증 필터를 거쳐 운영자 조회의 노출 범위와 발송 중지 상태를 확인한다. */
class FailedEmailApiTests extends NotificationApiSupport {

    private static final String BASE = "/api/v1/admin/email-deliveries";
    private static final String LIST = BASE + "/failures";
    private static final String RETRY = BASE + "/{id}/retry";

    /** 개인 알림함의 회원 권한으로는 전역 실패 내역을 읽거나 조치할 수 없다. */
    @Test
    void restrictsBothEndpointsAndValidatesArguments() throws Exception {
        mvc.perform(get(LIST)).andExpect(status().isUnauthorized());
        for (var role : new String[]{"OWNER", "INSTRUCTOR"}) {
            var token = bearer(member(role));
            mvc.perform(get(LIST).header("Authorization", token)).andExpect(status().isForbidden());
            mvc.perform(post(RETRY, UUID.randomUUID()).header("Authorization", token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"attemptCount\":4}"))
                    .andExpect(status().isForbidden());
        }
        var admin = bearer(member("OPERATOR"));
        for (var invalid : new String[]{"?size=0", "?size=51", "?cursor=invalid"}) {
            mvc.perform(get(LIST + invalid).header("Authorization", admin)).andExpect(status().isBadRequest());
        }
        for (var invalid : new String[]{"{}", "{\"attemptCount\":0}"}) {
            mvc.perform(post(RETRY, UUID.randomUUID()).header("Authorization", admin)
                    .contentType(MediaType.APPLICATION_JSON).content(invalid)).andExpect(status().isBadRequest());
        }
    }

    /** 목록은 상태와 채널을 먼저 거른다. 기준 행이 재예약돼도 다음 페이지의 순서가 유지된다. */
    @Test
    void pagesFailuresWithoutLeakingRawValuesAndRejectsRetryWhileDisabled() throws Exception {
        var admin = bearer(member("OPERATOR"));
        var recipient = member("OWNER");
        var first = UUID.fromString("00000000-0000-0000-0000-000000000011");
        var second = UUID.fromString("00000000-0000-0000-0000-000000000012");
        delivery(recipient, first, "EMAIL", "FAILED", "RETRY_EXHAUSTED");
        delivery(recipient, second, "EMAIL", "FAILED", "raw-error@example.invalid");
        delivery(recipient, UUID.randomUUID(), "PUSH", "FAILED", "RETRY_EXHAUSTED");
        for (var state : new String[]{"SENT", "PENDING", "SKIPPED"}) {
            delivery(recipient, UUID.randomUUID(), "EMAIL", state, null);
        }
        var page = mvc.perform(get(LIST + "?size=1").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(first.toString()))
                .andExpect(jsonPath("$.items[0].errorCode").value("RETRY_EXHAUSTED"))
                .andExpect(jsonPath("$.items[0].attemptCount").value(4))
                .andExpect(jsonPath("$.items[0].failedAt").isNotEmpty())
                .andExpect(jsonPath("$.nextCursor").value(first.toString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(page).doesNotContain(recipient.toString(), "private-event", "@example.invalid", "provider");
        mvc.perform(post(RETRY, first).header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"attemptCount\":4}"))
                .andExpect(status().isConflict());
        db.update("update notification_delivery set delivery_state='PENDING', updated_at=now() where id=?", first);
        var last = mvc.perform(get(LIST + "?cursor=" + first).header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(second.toString()))
                .andExpect(jsonPath("$.items[0].errorCode").value("UNCLASSIFIED"))
                .andExpect(jsonPath("$.nextCursor").isEmpty()).andReturn().getResponse().getContentAsString();
        assertThat(last).doesNotContain("raw-error", "@example.invalid", "private-event", recipient.toString());
    }

    /** 같은 시각의 서로 다른 알림에 발송 결과를 하나씩 연결한다. */
    private void delivery(UUID recipient, UUID id, String channel, String state, String code) {
        var notification = put(recipient, UUID.randomUUID(), "SLOT_SELECT_REQUEST", AT);
        db.update("""
                insert into notification_delivery
                    (id, notification_id, channel, delivery_state, attempt_count, last_error_code, created_at, updated_at)
                values (?, ?, ?, ?, 4, ?, ?, ?)
                """, id, notification, channel, state, code, Timestamp.from(AT), Timestamp.from(AT.plusSeconds(60)));
    }
}
