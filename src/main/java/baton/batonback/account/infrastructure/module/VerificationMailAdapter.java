package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.EmailVerificationMail;
import baton.batonback.account.application.port.VerificationMailPort;
import baton.batonback.platform.TransactionalMail;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** DB 커밋 뒤 발급 목적에 맞는 링크만 만들어 전송한다. */
@Component
@RequiredArgsConstructor
class VerificationMailAdapter implements VerificationMailPort {

    private final TransactionalMail mail;
    private final Clock clock;

    /** 요청의 Host 헤더를 사용하지 않고 토큰은 웹 서버에 전달되지 않는 URL 조각에 넣는다. */
    @Override
    public void sendEmailVerification(EmailVerificationMail input) {
        if (!clock.instant().isBefore(input.expiresAt())) {
            return;
        }
        String action;
        String title;
        switch (input.purpose()) {
            case EMAIL_VERIFY -> {
                action = "verify-email";
                title = "이메일 인증";
            }
            case NOTIFICATION_EMAIL_VERIFY -> {
                action = "verify-notification-email";
                title = "알림 이메일 인증";
            }
            case PASSWORD_RESET -> {
                action = "reset-password";
                title = "비밀번호 재설정";
            }
            default -> throw new IllegalArgumentException("지원하지 않는 인증 목적입니다.");
        }
        String link = "https://www.baton26.kr/auth#action=" + action + "&challengeId="
                + input.challengeId() + "&token=" + input.secret().value();
        mail.deliver(input.recipient().value(), "[바톤] " + title,
                "아래 링크를 열고 " + title + "을 완료해 주세요.\n\n" + link
                        + "\n\n직접 요청하지 않으셨다면 이 메일을 무시해 주세요. 링크를 다른 사람과 공유하지 마세요.");
    }
}
