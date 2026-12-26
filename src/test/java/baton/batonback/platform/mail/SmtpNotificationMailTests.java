package baton.batonback.platform.mail;

import baton.batonback.platform.NotificationMail;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 실제 SES 자격 없이 발송 설정과 단일 수신자 검증을 확인한다. */
class SmtpNotificationMailTests {

    /** 가입 메일만 설정하거나 서비스 메일만 켠 상태에서는 외부로 연결하지 않는다. */
    @Test
    void requiresBothSwitches() {
        var config = new SesMailConfiguration();
        assertThat(config.notificationMail(true, false, "", "").send("a@example.invalid", "제목", "본문"))
                .isEqualTo(NotificationMail.Result.REJECTED);
        assertThat(config.notificationMail(false, true, "", "").send("a@example.invalid", "제목", "본문"))
                .isEqualTo(NotificationMail.Result.REJECTED);
    }

    /** 잘못된 주소는 전송 전에 거절하고, 올바른 주소는 SMTP가 정상 반환한 뒤에만 성공 처리한다. */
    @Test
    void reportsAcceptanceOnlyForValidSingleRecipient() {
        var sender = mock(MailSender.class);
        var mail = new SmtpNotificationMail(sender, new SesMailConfiguration());
        assertThat(mail.send("a@example.invalid,b@example.invalid", "제목", "본문"))
                .isEqualTo(NotificationMail.Result.REJECTED);
        verifyNoInteractions(sender);
        assertThat(mail.send("a@example.invalid", "제목", "본문")).isEqualTo(NotificationMail.Result.ACCEPTED);
        verify(sender).send(any(SimpleMailMessage.class));
    }
}
