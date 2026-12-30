package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.account.api.MemberErasure;
import baton.batonback.notification.api.ExpiredNotifications;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 탈퇴자의 발송 대기·발송 내역과 알림을 없애고 다른 당사자에게 필요한 알림은 보존한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class NotificationErasure implements ExpiredNotifications {

    private final EntityManager em;

    /** 원래 탈퇴 트랜잭션 안에서만 실행해 중간 상태를 남기지 않는다. */
    @EventListener
    public void erase(MemberErasure event) {
        remove("recipient_id", List.of(event.member()));
    }

    /** {@inheritDoc} */
    @Override
    public void reports(List<UUID> ids) {
        remove("report_id", ids);
    }

    /** {@inheritDoc} */
    @Override
    public void matches(List<UUID> ids) {
        remove("case_id", ids);
    }

    /** 외래 키의 역순으로 삭제한다. 열 이름은 이 클래스 내부 상수로만 지정한다. */
    private void remove(String column, List<UUID> ids) {
        if (ids.isEmpty()) return;
        String target = " from notification where " + column + " in (:ids)";
        em.createNativeQuery("delete from notification_delivery where notification_id in (select id" + target + ")")
                .setParameter("ids", ids).executeUpdate();
        em.createNativeQuery("delete" + target).setParameter("ids", ids).executeUpdate();
    }
}
