package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.api.SafetyNotifications;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 신고가 처리된 트랜잭션 안에서만 서비스 알림을 생성한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaSafetyNotifications implements SafetyNotifications {

    private final EntityManager em;

    /** 신고 결과 화면이 신고자 본인인지 다시 확인한다. */
    @Override
    public void resolved(UUID reporter, UUID report, Instant at) {
        insert(reporter, "REPORT_RESOLVED", report, report, at);
    }

    /** 신고자 결과 알림과 연결할 수 없는 별도 사건 키를 쓴다. */
    @Override
    public void notifyMember(UUID member, Notice notice, UUID event, Instant at) {
        insert(member, notice.name(), event, null, at);
    }

    /** 알림에는 내부 메모와 조치 근거를 저장하지 않는다. */
    private void insert(UUID member, String kind, UUID event, UUID report, Instant at) {
        em.createNativeQuery("""
                insert into notification (id,recipient_id,event_key,kind,report_id,created_at)
                values (:id,:member,:key,:kind,:report,:at)
                """).setParameter("id", UUID.randomUUID()).setParameter("member", member)
                .setParameter("key", kind + ":" + event).setParameter("kind", kind)
                .setParameter("report", report).setParameter("at", at).executeUpdate();
    }
}
