package baton.batonback.notification;

import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.notification.api.OperatorNotifications;
import baton.batonback.notification.api.OperatorNotifications.CleanupJob;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 운영자 홈에서 일반 알림과 정리 실패 알림을 구분하고 본인만 확인할 수 있는지 검증한다. */
@TestPropertySource(properties = "baton.privacy.cron=-")
class PrivacyFailureInboxApiTests extends NotificationApiSupport {

    private static final String FAILURES = PATH + "?scope=PRIVACY_CLEANUP";
    private static final String COUNT = PATH + "/unread-count?scope=PRIVACY_CLEANUP";
    private static final String READ = PATH + "/{id}/read";
    private static final String KIND = "PRIVACY_CLEANUP_FAILED";

    @Autowired private OperatorNotifications notifications;

    /** 일반 알림이 더 최신이어도 범위와 읽음 조건을 DB 페이지 제한보다 먼저 적용한다. */
    @Test
    void pagesOnlyUnreadFailuresAndPreservesOtherNotifications() throws Exception {
        var operator = member("OPERATOR");
        String token = bearer(operator);
        notifications.privacyCleanupFailed(CleanupJob.DISCLOSURES_AND_CONDITIONS, AT);
        notifications.privacyCleanupFailed(CleanupJob.REPORTS, AT.plusSeconds(1));
        notifications.privacyCleanupFailed(CleanupJob.MATCH_RESULTS, AT.plusSeconds(2));
        var general = put(operator, UUID.randomUUID(), "ACCOUNT_NOTICE", AT.plusSeconds(3));
        String page = FAILURES + "&filter=UNREAD&size=1";
        String json = mvc.perform(get(page).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value(KIND))
                .andExpect(jsonPath("$.items[0].summary", containsString("매칭 결과 정리")))
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> item = JsonPath.read(json, "$.items[0]");
        assertThat(item).containsOnlyKeys("id", "kind", "category", "title", "summary", "createdAt", "readAt");
        String cursor = JsonPath.read(json, "$.nextCursor");
        assertThat(cursor).isEqualTo(item.get("id"));
        expectCount(token, COUNT, 3);
        expectCount(token, PATH + "/unread-count", 4);
        mvc.perform(post(READ, cursor).header("Authorization", token)).andExpect(status().isOk());
        expectCount(token, COUNT, 2);
        mvc.perform(get(page + "&cursor=" + cursor).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].summary", containsString("신고 자료 정리")));
        mvc.perform(get(FAILURES + "&filter=UNREAD").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].summary", containsString("공개 동의와 매칭 조건 정리")));
        mvc.perform(get(FAILURES).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].readAt").isNotEmpty());
        var foreign = put(member("OPERATOR"), UUID.randomUUID(), KIND, AT.plusSeconds(4));
        for (var hidden : new UUID[]{general, foreign}) {
            mvc.perform(get(page + "&cursor=" + hidden).header("Authorization", token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        }
        assertThat(readAt(general)).isNull();
    }

    /** 운영자 전용 범위를 일반 회원이 지정할 수 없고 잘못 저장된 행도 일반 조회와 읽기에서 제외한다. */
    @Test
    void requiresCurrentOperatorRoleForListingCountingAndReading() throws Exception {
        for (String path : new String[]{FAILURES, COUNT}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
        for (String role : new String[]{"OWNER", "INSTRUCTOR"}) {
            var user = member(role);
            String token = bearer(user);
            var hidden = put(user, UUID.randomUUID(), KIND, AT.plusSeconds(1));
            var visible = put(user, UUID.randomUUID(), "ACCOUNT_NOTICE", AT);
            for (String path : new String[]{FAILURES, COUNT}) {
                mvc.perform(get(path).header("Authorization", token))
                        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
            }
            mvc.perform(get(PATH).header("Authorization", token)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(visible.toString()));
            mvc.perform(get(PATH + "?cursor=" + hidden).header("Authorization", token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
            expectCount(token, PATH + "/unread-count", 1);
            mvc.perform(post(READ, hidden).header("Authorization", token)).andExpect(status().isNotFound());
            mvc.perform(post(PATH + "/read-all").header("Authorization", token)).andExpect(status().isNoContent());
            assertThat(readAt(visible)).isNotNull();
            assertThat(readAt(hidden)).isNull();
        }
    }

    /** 과거 키와 알 수 없는 키는 같은 고정 문구로 표시하고 웹에서 명시적으로 읽어야 시각이 남는다. */
    @Test
    void handlesLegacyAlertsAndRequiresCsrfForWebAcknowledgement() throws Exception {
        var operator = member("OPERATOR");
        var old = put(operator, UUID.randomUUID(), KIND, AT);
        var unknown = put(operator, UUID.randomUUID(), KIND, AT.plusSeconds(1));
        db.update("update notification set event_key=? where id=?", KIND + ":" + UUID.randomUUID(), old);
        db.update("update notification set event_key=? where id=?",
                KIND + ":untrusted-value:" + UUID.randomUUID(), unknown);
        var cookie = new Cookie("__Host-baton-access", service.login(address(operator), PASSWORD, Mode.SESSION).access());
        String response = mvc.perform(get(FAILURES).cookie(cookie)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].summary").value("발생 시각에 해당하는 서버의 정리 작업 기록을 확인해 주세요."))
                .andExpect(jsonPath("$.items[1].summary").value("발생 시각에 해당하는 서버의 정리 작업 기록을 확인해 주세요."))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("untrusted-value", operator.toString());
        mvc.perform(post(READ, old).cookie(cookie)).andExpect(status().isForbidden());
        assertThat(readAt(old)).isNull();
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        String header = JsonPath.read(csrf.getContentAsString(), "$.header");
        String mask = JsonPath.read(csrf.getContentAsString(), "$.token");
        var csrfCookie = csrf.getCookie("__Host-baton-csrf");
        mvc.perform(post(READ, old).cookie(cookie, csrfCookie).header(header, mask))
                .andExpect(status().isOk()).andExpect(jsonPath("$.destination").isEmpty());
        var firstRead = readAt(old);
        assertThat(firstRead).isNotNull();
        mvc.perform(post(READ, old).cookie(cookie, csrfCookie).header(header, mask))
                .andExpect(status().isOk()).andExpect(jsonPath("$.readAt").value(firstRead.toString()));
        assertThat(readAt(old)).isEqualTo(firstRead);
        assertThat(readAt(unknown)).isNull();
    }

    /** 알 수 없는 범위를 전체 조회로 해석하지 않는다. */
    @Test
    void rejectsInvalidScope() throws Exception {
        String token = bearer(member("OPERATOR"));
        for (String path : new String[]{PATH, PATH + "/unread-count"}) {
            mvc.perform(get(path).param("scope", "UNKNOWN").header("Authorization", token))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REQUEST_INVALID"));
        }
    }

    /** 목록을 연 뒤와 조회 범위를 바꾼 뒤의 미읽음 수를 검사한다. */
    private void expectCount(String token, String path, int count) throws Exception {
        mvc.perform(get(path).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(count));
    }
}
