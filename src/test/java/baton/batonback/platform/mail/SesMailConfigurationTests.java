package baton.batonback.platform.mail;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 외부로 연결하지 않고 서울 SES의 전송 조건과 수신자 제한을 검증한다. */
class SesMailConfigurationTests {

    /** TLS를 요청만 하고 평문으로 전환하는 설정을 허용하지 않는다. */
    @Test
    void requiresAuthenticatedTls() {
        var config = new SesMailConfiguration();
        var sender = config.sender("example", "example");
        assertThat(sender.getHost()).isEqualTo("email-smtp.ap-northeast-2.amazonaws.com");
        assertThat(sender.getJavaMailProperties()).containsEntry("mail.smtp.starttls.required", "true")
                .containsEntry("mail.smtp.ssl.checkserveridentity", "true");
        assertThatThrownBy(() -> config.transactionalMail(true, "", "", null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> config.message("a@a.example,b@b.example", "제목", "본문"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(config.message("a@a.example", "제목", "본문").getTo()).containsExactly("a@a.example");
    }
}
