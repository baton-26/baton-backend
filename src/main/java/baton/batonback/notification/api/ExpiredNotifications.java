package baton.batonback.notification.api;

import java.util.List;
import java.util.UUID;

/** 참조하던 자료가 보관 기한을 지나 실제로 사라질 때만 연관 알림을 정리한다. */
public interface ExpiredNotifications {

    /** 신고 및 처리 결과 알림을 정리한다. */
    void reports(List<UUID> ids);

    /** 종료된 매칭에 연결된 알림을 정리한다. */
    void matches(List<UUID> ids);
}
