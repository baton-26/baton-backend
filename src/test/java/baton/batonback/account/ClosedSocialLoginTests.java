package baton.batonback.account;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입을 열지 않은 상태에서도 이미 가입한 사용자의 로그인은 허용한다. */
class ClosedSocialLoginTests extends SocialApiSupport {

    /** 콜백 이후 가입 설정이 닫혔다면 임시 정보의 유무와 관계없이 완료 요청을 거절한다. */
    @Test
    void refusesDirectSignupWhenGateClosed() throws Exception {
        mvc.perform(webPost("/api/v1/accounts/social", """
                        {"role":"OWNER","agreedTerms":[{"type":"SERVICE_TERMS","version":"0.1"},
                            {"type":"PRIVACY_POLICY","version":"0.1"}]}
                        """)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SIGNUP_DISABLED"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    /** 같은 이메일을 쓴 회원이 있어도 제공자 회원 번호가 다르면 가입 대기로 보낼 수 없다. */
    @Test
    void closedGateDoesNotAffectExistingMembers() throws Exception {
        UUID id = member("INSTRUCTOR");
        String subject = UUID.randomUUID().toString();
        db.update("update auth_identity set provider='GOOGLE', provider_subject=?, password_hash=null where account_id=?",
                subject, id);
        mvc.perform(callback(begin(identity("unknown", address(id), true), false)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SIGNUP_DISABLED"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(callback(begin(identity("new", null, false), false)).accept(MediaType.TEXT_HTML))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/auth#action=social-error&reason=failed"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(callback(begin(identity(subject, null, false), false)))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-login"));
    }
}
