package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.account.domain.challenge.ChallengePurpose;
import baton.batonback.account.domain.challenge.OneTimeSecret;
import java.time.Clock;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** 회원이 메일을 열었을 때 화면으로 넘기는 세 종류의 링크를 검사한다. */
class VerificationMailAdapterTests {

    /** 쿼리 문자열에 비밀값이 없으며 만료된 링크는 보내지 않는다. */
    @Test
    void linksUseTrustedOriginAndFragment() {
        var clock = Clock.systemUTC();
        var bodies = new ArrayList<String>();
        var adapter = new VerificationMailAdapter((address, subject, text) -> bodies.add(text), clock);
        var secret = OneTimeSecret.generate();
        var id = UUID.randomUUID();
        var email = new EmailAddress("test@example.invalid");
        for (var purpose : new ChallengePurpose[]{ChallengePurpose.EMAIL_VERIFY,
                ChallengePurpose.NOTIFICATION_EMAIL_VERIFY, ChallengePurpose.PASSWORD_RESET}) {
            adapter.sendEmailVerification(new EmailVerificationMail(id, email, secret,
                    clock.instant().plusSeconds(120), purpose));
            adapter.sendEmailVerification(new EmailVerificationMail(id, email, secret,
                    clock.instant().minusSeconds(1), purpose));
        }
        assertThat(bodies).hasSize(3);
        assertThat(bodies.get(1)).contains("#action=verify-notification-email&challengeId=" + id,
                "&token=" + secret.value()).doesNotContain("?token=");
        assertThat(bodies.getFirst()).contains("https://www.baton26.kr/auth#action=verify-email&challengeId=" + id);
        assertThat(bodies.getLast()).contains("#action=reset-password", "&token=" + secret.value())
                .doesNotContain("?token=");
    }
}
