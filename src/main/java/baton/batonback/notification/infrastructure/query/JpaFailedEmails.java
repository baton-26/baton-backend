package baton.batonback.notification.infrastructure.query;

import baton.batonback.notification.api.FailedDeliveries;
import baton.batonback.notification.application.query.FailedEmails;
import baton.batonback.notification.domain.delivery.EmailDelivery.Failure;
import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 수신자 정보와 업무 원문을 제외한 발송·알림 두 행의 최소 열만 결합한다. */
@Repository
@RequiredArgsConstructor
class JpaFailedEmails implements FailedEmails, FailedDeliveries {

    private final EntityManager em;

    /** 알 수 없는 종류나 오류 문자열도 고정된 코드로만 응답한다. */
    private record Row(UUID id, String kind, String error, int attempts, Instant failedAt) {

        /** 내부 저장값을 목록 항목으로 변환한다. */
        Item item() {
            return new Item(id, NotificationKind.from(kind), Failure.from(error), attempts, failedAt);
        }
    }

    /** 이전 페이지의 마지막 행이 재예약돼도 바뀌지 않는 생성 시각과 ID로 이어 읽는다. */
    @Override
    @Transactional(readOnly = true)
    public Slice<Item> list(CurrentUser user, UUID cursor, int size) {
        user.require("OPERATOR");
        int limit = Slice.limit(size);
        String after = cursor == null ? "" : """
                 and exists (select c.id from EmailDeliveryJpaEntity c
                     where c.id = :cursor and c.channel = 'EMAIL'
                     and (d.createdAt < c.createdAt or (d.createdAt = c.createdAt and d.id > c.id)))
                """;
        var query = em.createQuery("""
                select d.id, n.kind, d.lastErrorCode, d.attemptCount, d.updatedAt
                from EmailDeliveryJpaEntity d join NotificationJpaEntity n on n.id = d.notificationId
                where d.channel = 'EMAIL' and d.deliveryState = FAILED
                """ + after + " order by d.createdAt desc, d.id asc", Row.class)
                .setMaxResults(limit);
        if (cursor != null) query.setParameter("cursor", cursor);
        return Slice.from(query.getResultList().stream().map(Row::item).toList(), size, Item::id);
    }

    /** 저장소에 남은 공급자 응답을 알림 모듈 밖으로 내보내지 않는다. */
    private record FailureRow(UUID id, Instant failedAt, String code) {

        /** 발송 실패 상세와 같은 기준으로 알 수 없는 값을 UNCLASSIFIED로 바꾼다. */
        Delivery summary() {
            return new Delivery(id, failedAt, Failure.from(code).name());
        }
    }

    /** 통합 현황에 필요한 발송 번호와 시각, 정해진 오류 코드만 조회한다. */
    @Override
    public List<Delivery> failedDeliveries(UUID after, int limit) {
        String cursor = after == null ? "" : " and d.id > :after";
        var query = em.createQuery("""
                select d.id, d.updatedAt, d.lastErrorCode from EmailDeliveryJpaEntity d
                where d.channel = 'EMAIL' and d.deliveryState = FAILED
                """ + cursor + " order by d.id", FailureRow.class).setMaxResults(limit);
        if (after != null) query.setParameter("after", after);
        return query.getResultList().stream().map(FailureRow::summary).toList();
    }
}
