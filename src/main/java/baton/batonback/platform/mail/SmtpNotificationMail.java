package baton.batonback.platform.mail;

import baton.batonback.platform.NotificationMail;
import java.net.ConnectException;
import lombok.RequiredArgsConstructor;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.util.MailConnectException;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;

/** 인증 링크의 비동기 실행기와 분리해 실제 SMTP 접수가 끝날 때까지 기다린다. */
@RequiredArgsConstructor
final class SmtpNotificationMail implements NotificationMail {

    private final MailSender sender;
    private final SesMailConfiguration configuration;

    /** 실패 원문에는 수신 주소가 포함될 수 있으므로 결과 코드만 전달한다. */
    @Override
    public Result send(String recipient, String title, String body) {
        try {
            sender.send(configuration.message(recipient, title, body));
            return Result.ACCEPTED;
        } catch (IllegalArgumentException | MailAuthenticationException invalid) {
            return Result.REJECTED;
        } catch (MailSendException failure) {
            // Spring은 단일 메일 거절도 묶음 예외로 전달한다. 연결 단계 실패라면 원인에 있다.
            var failures = failure.getMessageExceptions();
            return classify(failures.length == 1 ? failures[0] : failure.getCause());
        } catch (RuntimeException failure) {
            return Result.UNKNOWN;
        }
    }

    /** 연결 실패와 명시적 거절만 미접수로 단정한다. 본문 전송 후 응답 유실은 접수 여부를 모른다. */
    private Result classify(Throwable cause) {
        while (cause != null) {
            if (cause instanceof MailConnectException || cause instanceof ConnectException) {
                return Result.TEMPORARY_FAILURE;
            }
            if (cause instanceof SMTPSendFailedException send) return response(send.getReturnCode());
            if (cause instanceof SMTPAddressFailedException address) return response(address.getReturnCode());
            cause = cause.getCause();
        }
        return Result.UNKNOWN;
    }

    /** SMTP 오류 메시지에 포함된 숫자나 주소를 해석하지 않고 응답 코드만 확인한다. */
    private Result response(int code) {
        if (code >= 400 && code < 500) return Result.TEMPORARY_FAILURE;
        if (code >= 500 && code < 600) return Result.REJECTED;
        return Result.UNKNOWN;
    }
}
