package baton.batonback.notification.infrastructure.persistence;

import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.notification.domain.inbox.NotificationRead;
import baton.batonback.notification.domain.inbox.NotificationReads;
import baton.batonback.notification.infrastructure.InboxVisibility;
import baton.batonback.platform.CurrentUser;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 개별·전체 요청이 경합해도 수신자와 미읽음 조건을 갱신문에서 함께 검사한다. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JpaNotificationReads implements NotificationReads {

    private static final String MARK_AS_READ = """
            update NotificationJpaEntity n set n.readAt = :at
            where n.recipientId = :recipient and n.readAt is null
            """;

    private final EntityManager em;

    /** 읽음 처리 후 공개할 이동 정보로 변환하기 위한 최소한의 값이다. */
    private record Row(UUID id, Instant readAt, String kind, UUID caseId, UUID jobId, UUID verificationId) {

        /** 저장된 사건 종류에 대응하는 화면만 선택한다. */
        NotificationRead receipt() {
            return NotificationRead.of(id, readAt, NotificationKind.from(kind), caseId, jobId, verificationId);
        }
    }

    /** 이미 읽은 행은 갱신하지 않는다. 재요청에도 최초 처리자가 저장한 시각을 그대로 반환한다. */
    @Override
    public Optional<NotificationRead> read(CurrentUser recipient, UUID id, Instant at) {
        var visibility = InboxVisibility.personal(recipient);
        em.createQuery(MARK_AS_READ + " and n.id = :id" + visibility.condition())
                .setParameter("recipient", recipient.id()).setParameter("at", at).setParameter("id", id).executeUpdate();

        var row = em.createQuery("""
                select n.id, n.readAt, n.kind, n.caseId, n.jobRequestId, n.verificationId
                from NotificationJpaEntity n
                where n.id = :id and n.recipientId = :recipient and n.readAt is not null
                """ + visibility.condition(), Row.class)
                .setParameter("id", id).setParameter("recipient", recipient.id()).getSingleResultOrNull();
        return Optional.ofNullable(row).map(Row::receipt);
    }

    /** 먼저 ID 목록을 가져오는 과정 없이 한 번의 UPDATE로 처리한다. */
    @Override
    public void readAll(CurrentUser recipient, Instant at) {
        em.createQuery(MARK_AS_READ + InboxVisibility.personal(recipient).condition())
                .setParameter("recipient", recipient.id()).setParameter("at", at).executeUpdate();
    }
}
