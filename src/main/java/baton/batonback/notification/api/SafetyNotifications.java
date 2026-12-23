package baton.batonback.notification.api;

import java.time.Instant;
import java.util.UUID;

/** 검토 결과는 신고자용 알림과 상대방용 안내를 분리한다. */
public interface SafetyNotifications {

    /** 원문이나 신고자 식별 정보를 상대 알림에 넣지 않는다. */
    enum Notice { ACCOUNT_NOTICE, ACCOUNT_WARNING, ACCOUNT_SUSPENDED, SUSPENSION_REVOKED }

    /** 신고자 본인만 접수 결과를 조회할 수 있게 한다. */
    void resolved(UUID reporter, UUID report, Instant at);

    /** 상대에게는 신고를 참조하지 않는 서비스 안내만 보낸다. */
    void notifyMember(UUID member, Notice notice, UUID event, Instant at);
}
