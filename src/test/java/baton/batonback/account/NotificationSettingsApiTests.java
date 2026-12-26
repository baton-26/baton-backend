package baton.batonback.account;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.account.api.AccountContact;
import baton.batonback.account.application.port.LoginStore.Mode;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 로그인과 PostgreSQL을 거쳐 이메일 설정 저장, 발송 자격과 동시 수정을 확인한다. */
class NotificationSettingsApiTests extends AuthenticatedApiSupport {

    private static final String PATH = "/api/v1/accounts/me/notification-settings";
    @Autowired private AccountContact contact;

    /** 클라이언트가 조회한 버전과 선택 세 가지를 모두 보낸다. */
    private String body(long version, boolean email, boolean recommendations, boolean interviews) {
        return """
                {"rowVersion":%d,"email":%b,"recommendations":%b,"interviews":%b}
                """.formatted(version, email, recommendations, interviews);
    }

    /** 로그인한 기기의 수신 설정 변경 요청이다. */
    private ResultActions save(String token, String body) throws Exception {
        return mvc.perform(put(PATH).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 응답에는 잠금 버전과 선택 항목만 있어야 한다. */
    private void expectSettings(String token, int version, boolean email, boolean recommendations,
                                boolean interviews) throws Exception {
        var result = mvc.perform(get(PATH).header("Authorization", token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> settings = JsonPath.read(result, "$");
        assertThat(settings).isEqualTo(Map.of("rowVersion", version, "email", email,
                "recommendations", recommendations, "interviews", interviews));
    }

    /** 전체 수신을 껐다 켜도 세부 선택과 계정 안내를 유지하며 다른 회원의 설정은 바뀌지 않는다. */
    @Test
    void preservesSelectionsAcrossMasterSwitchAndOtherMembers() throws Exception {
        var user = member("OWNER");
        var token = bearer(user);
        var other = bearer(member("INSTRUCTOR"));
        expectSettings(token, 0, true, true, true);
        save(token, body(0, false, true, false)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rowVersion").value(1));
        expectSettings(token, 1, false, true, false);
        assertThat(contact.canReceiveRecommendation(user)).isFalse();
        assertThat(contact.canReceiveInterviewChange(user)).isFalse();
        assertThat(contact.canReceiveNotice(user)).isTrue();

        save(token, body(1, true, true, false)).andExpect(status().isOk());
        expectSettings(token, 2, true, true, false);
        assertThat(contact.canReceiveRecommendation(user)).isTrue();
        assertThat(contact.canReceiveInterviewChange(user)).isFalse();
        save(token, body(2, true, false, true)).andExpect(status().isOk());
        assertThat(contact.canReceiveRecommendation(user)).isFalse();
        assertThat(contact.canReceiveInterviewChange(user)).isTrue();
        save(token, body(3, true, false, true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rowVersion").value(3));
        save(token, body(2, false, false, false)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        expectSettings(token, 3, true, false, true);
        expectSettings(other, 0, true, true, true);
        assertThat(db.queryForObject("select info_version from account where id=?", Integer.class, user)).isOne();
    }

    /** 필수 안내도 이메일이 확인되지 않았거나 정지된 계정에 발송하지 않는다. */
    @Test
    void stillRequiresVerifiedEmailAndActiveAccount() {
        var user = member("INSTRUCTOR");
        db.update("update account set email_verified_at=null where id=?", user);
        expectIneligible(user);
        db.update("update account set email_verified_at=now(), status='SUSPENDED' where id=?", user);
        expectIneligible(user);
    }

    /** 주소와 계정 상태 검사는 모든 주제에서 동일하다. */
    private void expectIneligible(UUID member) {
        assertThat(contact.canReceiveNotice(member)).isFalse();
        assertThat(contact.canReceiveRecommendation(member)).isFalse();
        assertThat(contact.canReceiveInterviewChange(member)).isFalse();
    }

    /** 누락·잘못된 JSON 타입과 회원 ID 주입, 필수 안내 해제 시도를 거부한다. */
    @Test
    void rejectsMalformedOrExtraFields() throws Exception {
        String token = bearer(member("INSTRUCTOR"));
        String valid = body(0, true, false, true);
        for (String invalid : new String[]{"{}", valid.replace("\"email\":true,", ""),
                valid.replace("false", "null"), valid.replace("false", "1"), valid.replace("false", "\"false\""),
                valid.replace(":0", ":-1"), valid.replace(":0", ":0.9"), valid.replace(":0", ":\"0\""),
                valid.replace("}", ",\"accountId\":\"" + UUID.randomUUID() + "\"}"),
                valid.replace("}", ",\"mandatory\":false}")}) {
            save(token, invalid).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REQUEST_INVALID"));
        }
        expectSettings(token, 0, true, true, true);
    }

    /** 웹 쿠키만 첨부한 변경은 거부하고 올바른 CSRF 토큰이 있어야 허용한다. */
    @Test
    void requiresLoginAndWebCsrf() throws Exception {
        String body = body(0, false, false, false);
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        var user = member("OWNER");
        var access = new Cookie("__Host-baton-access", service.login(address(user), PASSWORD, Mode.SESSION).access());
        mvc.perform(put(PATH).cookie(access).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        String header = JsonPath.read(csrf.getContentAsString(), "$.header");
        String mask = JsonPath.read(csrf.getContentAsString(), "$.token");
        mvc.perform(put(PATH).cookie(access, csrf.getCookie("__Host-baton-csrf")).header(header, mask)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rowVersion").value(1));
        assertThat(contact.canReceiveNotice(user)).isTrue();
    }

    /** 서로 다른 두 기기가 같은 버전을 수정하면 한 요청만 성공하고 다른 요청은 409를 받는다. */
    @Test
    void detectsConcurrentUpdatesFromTwoDevices() throws Exception {
        var user = member("INSTRUCTOR");
        String first = bearer(user);
        String second = bearer(user);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = pool.submit(() -> changeAtGate(gate, first, body(0, true, true, false)));
            var right = pool.submit(() -> changeAtGate(gate, second, body(0, true, false, true)));
            int leftStatus = left.get(15, TimeUnit.SECONDS);
            int rightStatus = right.get(15, TimeUnit.SECONDS);
            assertThat(new int[]{leftStatus, rightStatus}).containsExactlyInAnyOrder(200, 409);
            expectSettings(first, 1, true, leftStatus == 200, rightStatus == 200);
        }
    }

    /** 스레드 두 개가 준비된 뒤 각각 독립된 트랜잭션으로 저장한다. */
    private int changeAtGate(CyclicBarrier gate, String token, String body) throws Exception {
        gate.await(5, TimeUnit.SECONDS);
        return save(token, body).andReturn().getResponse().getStatus();
    }
}
