package baton.batonback.notification;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** PostgreSQL의 정렬과 필터, 실제 인증 필터를 함께 검증한다. */
class NotificationInboxApiTests extends NotificationApiSupport {

    /** 인증된 회원으로 목록이나 건수 조회를 요청한다. */
    private ResultActions query(String token, String suffix) throws Exception {
        return mvc.perform(get(PATH + suffix).header("Authorization", token)).andExpect(status().isOk());
    }

    /** 로그인하지 않은 접근, 빈 목록과 잘못된 필터·커서·크기를 확인한다. */
    @Test
    void validatesRequestsAndAcceptsEmptyInbox() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/unread-count")).andExpect(status().isUnauthorized());
        String token = bearer(member("OWNER"));
        query(token, "").andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.nextCursor").isEmpty());
        query(token, "/unread-count").andExpect(jsonPath("$.unreadCount").value(0));
        for (String invalid : new String[]{"size=0", "size=51", "filter=INTERNAL", "cursor=invalid"}) {
            mvc.perform(get(PATH + "?" + invalid).header("Authorization", token))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REQUEST_INVALID"));
        }
    }

    /** 건수는 탭과 무관하며 조회만으로 읽음 처리되지 않는다. 다른 회원의 커서도 쓸 수 없다. */
    @Test
    void filtersBeforePagingAndOnlyCountsMyUnreadNotices() throws Exception {
        UUID owner = member("OWNER");
        String token = bearer(owner);
        UUID other = put(member("OWNER"), UUID.randomUUID(), "RECONFIRM_REQUEST", AT.plusSeconds(4));
        UUID recommendation = put(owner, UUID.randomUUID(), "RESPONSE_DUE_SOON", AT);
        UUID interview = put(owner, UUID.randomUUID(), "INTERVIEW_PLACE_CHANGED", AT.plusSeconds(1));
        UUID account = put(owner, UUID.randomUUID(), "ACCOUNT_NOTICE", AT.plusSeconds(2));
        db.update("update notification set read_at=now() where id=?", account);

        query(token, "?filter=RECOMMENDATION&size=1")
                .andExpect(jsonPath("$.items[*].id", contains(recommendation.toString())))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        query(token, "?filter=INTERVIEW").andExpect(jsonPath("$.items[*].id", contains(interview.toString())));
        query(token, "?filter=ACCOUNT").andExpect(jsonPath("$.items[*].id", contains(account.toString())))
                .andExpect(jsonPath("$.items[0].readAt").isNotEmpty());
        query(token, "?filter=UNREAD").andExpect(jsonPath("$.items[*].id",
                contains(interview.toString(), recommendation.toString())));
        query(token, "?cursor=" + other).andExpect(jsonPath("$.items").isEmpty());
        query(token, "?cursor=" + UUID.randomUUID()).andExpect(jsonPath("$.items").isEmpty());
        query(token, "/unread-count").andExpect(jsonPath("$.unreadCount").value(2));
        assertThat(readAt(interview)).isNull();
    }

    /** 같은 시각에는 ID 순으로 이어 읽으며, 앞 페이지를 읽음 처리해도 누락이나 중복이 없다. */
    @Test
    void continuesAfterReadCursorAndNewArrival() throws Exception {
        UUID member = member("INSTRUCTOR");
        String token = bearer(member);
        UUID first = put(member, new UUID(0, 1), "RESPONSE_DUE_SOON", AT);
        UUID second = put(member, new UUID(0, 2), "MATCH_ENDED", AT);
        UUID third = put(member, UUID.randomUUID(), "RECONFIRM_REQUEST", AT.minusSeconds(1));
        var response = query(token, "?filter=UNREAD&size=1")
                .andExpect(jsonPath("$.items[*].id", contains(first.toString())))
                .andExpect(jsonPath("$.nextCursor").value(first.toString())).andReturn().getResponse();
        String cursor = JsonPath.read(response.getContentAsString(), "$.nextCursor");
        db.update("update notification set read_at=now() where id=?", first);
        put(member, UUID.randomUUID(), "RECONFIRM_REQUEST", AT.plusSeconds(1));
        query(token, "?filter=UNREAD&size=2&cursor=" + cursor)
                .andExpect(jsonPath("$.items[*].id", contains(second.toString(), third.toString())))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
    }

    /** 응답 필드 자체를 제한해 개인정보나 처리용 식별자가 목록에 섞이지 않게 한다. */
    @Test
    void limitsFieldsAndDoesNotEchoUnknownKinds() throws Exception {
        UUID recipient = member("INSTRUCTOR");
        put(recipient, UUID.randomUUID(), "INTERNAL_ONLY", AT);
        var result = query(bearer(recipient), "?filter=ACCOUNT")
                .andExpect(jsonPath("$.items[0].kind").value("SERVICE_NOTICE"))
                .andExpect(jsonPath("$.items[0].category").value("ACCOUNT"))
                .andExpect(jsonPath("$.items[0].title").isNotEmpty())
                .andExpect(jsonPath("$.items[0].summary").isNotEmpty())
                .andExpect(jsonPath("$.items[0].createdAt").value(AT.toString()))
                .andExpect(jsonPath("$.items[0].readAt").hasJsonPath())
                .andReturn().getResponse().getContentAsString();
        assertThat(result).doesNotContain("INTERNAL_ONLY", "private-event", recipient.toString());
        java.util.Map<String, Object> item = JsonPath.read(result, "$.items[0]");
        assertThat(item).containsOnlyKeys("id", "kind", "category", "title", "summary", "createdAt", "readAt");
    }
}
