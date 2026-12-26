package baton.batonback.notification;

import baton.batonback.account.application.port.LoginStore.Mode;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 인증과 DB 갱신을 거쳐 읽음 처리의 소유권, 멱등성과 경합을 검증한다. */
class NotificationReadApiTests extends NotificationApiSupport {

    private static final String ONE = PATH + "/{id}/read";
    private static final String ALL = PATH + "/read-all";

    /** 앱의 인증 정보로 알림을 읽는다. */
    private ResultActions one(String token, UUID id) throws Exception {
        return mvc.perform(post(ONE, id).header("Authorization", token));
    }

    /** 전체 읽음 시 읽을 대상이 없어도 응답은 같다. */
    private void all(String token) throws Exception {
        mvc.perform(post(ALL).header("Authorization", token)).andExpect(status().isNoContent());
    }

    /** 본인이 받은 적 없는 알림의 존재를 숨기며 전체 읽음으로 다른 사람의 알림을 변경하지 않는다. */
    @Test
    void enforcesOwnershipOnBothOperations() throws Exception {
        UUID target = put(member("OWNER"), UUID.randomUUID(), "ACCOUNT_NOTICE", AT);
        String token = bearer(member("INSTRUCTOR"));
        mvc.perform(post(ONE, target)).andExpect(status().isUnauthorized());
        mvc.perform(post(ALL)).andExpect(status().isUnauthorized());
        for (UUID id : new UUID[]{target, UUID.randomUUID()}) {
            one(token, id).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        all(token);
        assertThat(readAt(target)).isNull();
    }

    /** 같은 요청과 전체 읽음은 최초 시각 및 이메일 대기 상태를 유지한다. */
    @Test
    void preservesFirstReadAndEmailDelivery() throws Exception {
        UUID user = member("OWNER");
        String token = bearer(user);
        UUID first = put(user, UUID.randomUUID(), "ACCOUNT_WARNING", AT);
        UUID second = put(user, UUID.randomUUID(), "RESPONSE_DUE_SOON", AT);
        db.update("""
                insert into notification_delivery(id, notification_id, channel, delivery_state, created_at, updated_at)
                values (?, ?, 'EMAIL', 'PENDING', now(), now())
                """, UUID.randomUUID(), first);
        String result = one(token, first).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first.toString()))
                .andExpect(jsonPath("$.destination.screen").value("ACCOUNT"))
                .andExpect(jsonPath("$.destination.resourceId").isEmpty())
                .andReturn().getResponse().getContentAsString();
        Instant at = readAt(first);
        assertThat(at).isEqualTo(Instant.parse(JsonPath.read(result, "$.readAt")));
        assertThat(readAt(second)).isNull();
        assertThat(one(token, first).andReturn().getResponse().getContentAsString()).isEqualTo(result);
        mvc.perform(get(PATH + "/unread-count").header("Authorization", token))
                .andExpect(jsonPath("$.unreadCount").value(1));
        all(token);
        Instant secondAt = readAt(second);
        assertThat(secondAt).isNotNull();
        all(token);
        assertThat(readAt(first)).isEqualTo(at);
        assertThat(readAt(second)).isEqualTo(secondAt);
        mvc.perform(get(PATH + "/unread-count").header("Authorization", token))
                .andExpect(jsonPath("$.unreadCount").value(0));
        assertThat(db.queryForObject("select delivery_state from notification_delivery where notification_id=?",
                String.class, first)).isEqualTo("PENDING");
    }

    /** 웹 요청은 CSRF 검증을 통과해야 하고 이동 정보가 없는 알림도 읽을 수 있다. */
    @Test
    void protectsWebWritesAndSupportsNoDestination() throws Exception {
        UUID user = member("INSTRUCTOR");
        UUID id = put(user, UUID.randomUUID(), "UNKNOWN_EVENT", AT);
        var access = new Cookie("__Host-baton-access", service.login(address(user), PASSWORD, Mode.SESSION).access());
        mvc.perform(post(ONE, id).cookie(access)).andExpect(status().isForbidden());
        mvc.perform(post(ALL).cookie(access)).andExpect(status().isForbidden());
        assertThat(readAt(id)).isNull();
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        String header = JsonPath.read(csrf.getContentAsString(), "$.header");
        String mask = JsonPath.read(csrf.getContentAsString(), "$.token");
        mvc.perform(post(ONE, id).cookie(access, csrf.getCookie("__Host-baton-csrf")).header(header, mask))
                .andExpect(status().isOk()).andExpect(jsonPath("$.destination").hasJsonPath())
                .andExpect(jsonPath("$.destination").isEmpty());
        assertThat(readAt(id)).isNotNull();
    }

    /** 동시에 시작한 두 요청이 어느 순서로 실행되든 응답 시각과 최종 DB 값은 같아야 한다. */
    @Test
    void firstReadWinsWhenOneAndAllRace() throws Exception {
        UUID user = member("OWNER");
        String token = bearer(user);
        UUID id = put(user, UUID.randomUUID(), "ACCOUNT_NOTICE", AT);
        UUID other = put(user, UUID.randomUUID(), "PROFILE_CHECK", AT);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var individual = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                String result = one(token, id).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
                return Instant.parse(JsonPath.read(result, "$.readAt"));
            });
            var entire = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                all(token);
                return null;
            });
            entire.get(15, TimeUnit.SECONDS);
            assertThat(individual.get(15, TimeUnit.SECONDS)).isEqualTo(readAt(id));
            assertThat(readAt(other)).isNotNull();
        }
    }
}
