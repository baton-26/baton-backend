package baton.batonback.account;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입을 열지 않은 상태에서도 이미 가입한 사용자의 로그인은 허용한다. */
class ClosedSocialLoginTests extends SocialApiSupport {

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
        mvc.perform(callback(begin(identity(subject, null, false), false)))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-login"));
    }
}
