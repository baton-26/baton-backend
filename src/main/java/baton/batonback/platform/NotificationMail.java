package baton.batonback.platform;

/** 서비스 알림 한 건의 SMTP 접수 결과를 동기적으로 반환한다. 인증 링크 발송은 기존 경로를 쓴다. */
@FunctionalInterface
public interface NotificationMail {

    /** 수신자의 실제 열람과 분리한 발송사 접수 결과다. */
    enum Result { ACCEPTED, TEMPORARY_FAILURE, REJECTED, UNKNOWN }

    /** 한 주소에 일반 텍스트만 보낸다. 예외 메시지나 메일 원문을 발송 기록에 넣지 않는다. */
    Result send(String recipient, String title, String body);
}
