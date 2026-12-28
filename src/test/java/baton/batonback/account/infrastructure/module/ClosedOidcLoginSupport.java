package baton.batonback.account.infrastructure.module;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 신규 가입이 닫힌 상태에서 제공자별 기존 회원 로그인과 미가입자 거절을 검증한다. */
abstract class ClosedOidcLoginSupport extends OidcLoginApiSupport {

    /** 각 제공자에 대응하는 로컬 인증 서버를 사용한다. */
    ClosedOidcLoginSupport(LocalOidcProvider provider) {
        super(provider);
    }

    /** 미가입자에게 임시 가입 쿠키를 주지 않으며 기존 회원은 동일한 계정으로 로그인한다. */
    @Test
    void onlyExistingMembersCanSignIn() throws Exception {
        UUID id = member("OWNER");
        String subject = UUID.randomUUID().toString();
        db.update("update auth_identity set provider=?,provider_subject=?,password_hash=null where account_id=?",
                provider.name.toUpperCase(java.util.Locale.ROOT), subject, id);
        var unknown = begin();
        mvc.perform(callback(unknown, claims(unknown, "unknown"), provider.key))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SIGNUP_DISABLED"))
                .andExpect(header().doesNotExist("Set-Cookie"));

        var known = begin();
        var response = mvc.perform(callback(known, claims(known, subject), provider.key))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/auth#action=social-login"))
                .andReturn().getResponse();
        mvc.perform(get("/api/v1/auth/me").cookie(response.getCookie(ACCESS)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()));
    }
}
