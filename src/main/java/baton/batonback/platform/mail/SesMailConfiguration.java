package baton.batonback.platform.mail;

import baton.batonback.platform.NotificationMail;
import baton.batonback.platform.TransactionalMail;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** IMDS 접근을 컨테이너에 열지 않고 서울 SES로만 SMTP 전송한다. */
@Configuration(proxyBeanMethods = false)
class SesMailConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(SesMailConfiguration.class);

    /** SMTP 지연과 실패가 가입 여부에 따른 응답 시간 차이로 이어지지 않도록 작은 대기열을 둔다. */
    @Bean
    ThreadPoolTaskExecutor verificationMailExecutor() {
        var pool = new ThreadPoolTaskExecutor();
        pool.setThreadNamePrefix("verification-mail-");
        pool.setCorePoolSize(1);
        pool.setMaxPoolSize(3);
        pool.setQueueCapacity(50);
        pool.setWaitForTasksToCompleteOnShutdown(true);
        pool.setAwaitTerminationSeconds(10);
        return pool;
    }

    /** 개발 중에는 실수로 메일을 발송하지 않는다. 운영에서 활성화할 경우 전용 자격이 필수다. */
    @Bean
    TransactionalMail transactionalMail(@Value("${baton.ses.enabled:false}") boolean enabled,
            @Value("${baton.ses.username:}") String username, @Value("${baton.ses.password:}") String password,
            ThreadPoolTaskExecutor verificationMailExecutor) {
        if (!enabled) {
            return (recipient, subject, body) -> LOG.warn("SES 발송이 비활성 상태입니다.");
        }
        if (username.isBlank() || password.isBlank()) {
            throw new IllegalStateException("SES 발송에 필요한 설정이 없습니다.");
        }
        JavaMailSender sender = sender(username, password);
        return (recipient, subject, body) -> verificationMailExecutor.execute(() -> {
            try {
                sender.send(message(recipient, subject, body));
            } catch (RuntimeException failure) {
                // SMTP 예외 본문에는 전송 주소나 메시지가 포함될 수 있다.
                LOG.warn("인증 메일 발송 실패. 예외 종류={}", failure.getClass().getSimpleName());
            }
        });
    }

    /** 인증 메일만 활성화한 서버에서 서비스 알림이 발송되지 않도록 두 설정을 함께 확인한다. */
    @Bean
    NotificationMail notificationMail(@Value("${baton.ses.enabled:false}") boolean ses,
            @Value("${baton.notification.email.enabled:false}") boolean enabled,
            @Value("${baton.ses.username:}") String username, @Value("${baton.ses.password:}") String password) {
        if (!ses || !enabled) return (recipient, title, body) -> NotificationMail.Result.REJECTED;
        return new SmtpNotificationMail(sender(username, password), this);
    }

    /** 인증 전에 TLS 및 서버 이름을 반드시 검증하고 접속·읽기·쓰기 시간을 제한한다. */
    JavaMailSenderImpl sender(String username, String password) {
        var sender = new JavaMailSenderImpl();
        sender.setHost("email-smtp.ap-northeast-2.amazonaws.com");
        sender.setPort(587);
        sender.setUsername(username);
        sender.setPassword(password);
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        var options = sender.getJavaMailProperties();
        options.setProperty("mail.smtp.auth", "true");
        options.setProperty("mail.smtp.starttls.enable", "true");
        options.setProperty("mail.smtp.starttls.required", "true");
        options.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        options.setProperty("mail.smtp.connectiontimeout", "3000");
        options.setProperty("mail.smtp.timeout", "5000");
        options.setProperty("mail.smtp.writetimeout", "5000");
        return sender;
    }

    /** 수신자 목록이나 표시 이름을 이용한 추가 발송을 차단한다. */
    SimpleMailMessage message(String address, String subject, String body) {
        try {
            var recipient = new InternetAddress(address, true);
            recipient.validate();
            if (!address.equals(recipient.getAddress()) || recipient.isGroup()) {
                throw new AddressException();
            }
        } catch (AddressException invalid) {
            throw new IllegalArgumentException("메일 주소 형식이 잘못되었습니다.");
        }
        var message = new SimpleMailMessage();
        message.setFrom("no-reply@baton26.kr");
        message.setTo(address);
        message.setSubject(subject);
        message.setText(body);
        return message;
    }
}
