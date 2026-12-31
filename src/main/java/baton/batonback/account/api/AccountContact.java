package baton.batonback.account.api;

import baton.batonback.platform.NotificationMail;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 다른 모듈이 이메일 주소를 직접 가져가지 않고 발송 대상인지 확인한다. */
public interface AccountContact {

    /** 내부 장애 안내를 받을 수 있는 활성 운영자 번호만 반환한다. */
    List<UUID> activeOperators();

    /** 인증된 주소가 있는 활성 계정만 필수 안내를 받을 수 있다. */
    boolean canReceiveNotice(UUID id);

    /** 새 추천과 이메일 알림을 모두 허용하고 이메일 인증을 마친 회원인지 확인한다. */
    boolean canReceiveRecommendation(UUID id);

    /** 면접 변경 안내를 이메일로 보낼 수 있는지 확인한다. */
    boolean canReceiveInterviewChange(UUID id);

    /** 주소 원문을 외부 모듈에 노출하지 않고 커밋 직후 한 건을 보낼 수 있는 창구다. */
    @FunctionalInterface
    interface Mailbox {
        /** 수신자 한 명에게 고정 안내를 보내 접수 결과만 반환한다. */
        NotificationMail.Result send(String title, String body);
    }

    /** 실제 전송 직전에 확인해야 할 회원 설정이다. */
    enum Preference { REQUIRED, RECOMMENDATION, INTERVIEW }

    /** 활성 상태, 이메일 인증과 현재 수신 설정을 함께 확인한다. */
    Optional<Mailbox> mailbox(UUID id, Preference preference);
}
