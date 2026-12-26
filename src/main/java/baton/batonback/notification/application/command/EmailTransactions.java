package baton.batonback.notification.application.command;

import baton.batonback.account.api.AccountContact;
import baton.batonback.account.api.AccountContact.Preference;
import baton.batonback.notification.api.MatchMailEligibility;
import baton.batonback.notification.domain.delivery.EmailDeliveries;
import baton.batonback.notification.domain.delivery.EmailDelivery;
import baton.batonback.notification.domain.delivery.EmailTopic;
import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.platform.NotificationMail;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 선점과 완료를 별도 트랜잭션으로 커밋해 네트워크 I/O 동안 행 잠금을 잡지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class EmailTransactions {

    private final EmailDeliveries deliveries;
    private final AccountContact contacts;
    private final MatchMailEligibility matches;
    private final Clock clock;

    /** 전송 가능한 한 건이다. 회원의 주소와 업무 입력값을 필드로 보관하지 않는다. */
    public record Attempt(EmailDelivery.Claim claim, AccountContact.Mailbox mailbox, NotificationKind kind) {

        /** 서비스 알림함과 같은 고정 문구만 보내고 링크나 장소를 조합하지 않는다. */
        NotificationMail.Result send() {
            return mailbox.send("[바톤] " + kind.title(), kind.summary());
        }
    }

    /** 발송 작업을 최초로 켜기 전 쌓인 건은 이후 서버가 재시작되더라도 전송하지 않는다. */
    public Optional<Attempt> prepare(UUID id, Instant since) {
        var delivery = deliveries.lock(id).orElse(null);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (delivery == null || !delivery.due(now)) return Optional.empty();
        var at = delivery.excluded(since) ? null : eligibleAt(delivery, now).orElse(null);
        if (at == null) {
            deliveries.save(id, delivery.skip(), now);
            return Optional.empty();
        }
        if (at.isAfter(now)) {
            deliveries.save(id, delivery.defer(at), now);
            return Optional.empty();
        }
        var mailbox = contacts.mailbox(delivery.recipient(), preference(delivery));
        if (mailbox.isEmpty()) {
            deliveries.save(id, delivery.skip(), now);
            return Optional.empty();
        }
        // PostgreSQL의 마이크로초 정밀도로 처리 기한을 고정해 결과 기록 시 소유권을 비교한다.
        var change = delivery.start(now.plusSeconds(60));
        deliveries.save(id, change, now);
        var claim = new EmailDelivery.Claim(id, change.attempts(), change.leaseUntil());
        return Optional.of(new Attempt(claim, mailbox.get(), delivery.kind()));
    }

    /** 채용 확인과 추천 기한은 매칭에서 판단하고, 검수 결과는 별도 응답 기한이 없다. */
    private Optional<Instant> eligibleAt(EmailDelivery delivery, Instant at) {
        if (delivery.kind() == NotificationKind.VERIFICATION_RESULT) return Optional.of(at);
        if (delivery.matchId() == null) return Optional.empty();
        return matches.eligibleAt(delivery.matchId(), delivery.recipient(), delivery.kind().name(),
                delivery.eventKey(), at);
    }

    /** 알림의 공개 탭과 별개로 회원의 수신 설정 항목을 선택한다. */
    private Preference preference(EmailDelivery delivery) {
        return switch (EmailTopic.of(delivery.kind())) {
            case RECOMMENDATION -> Preference.RECOMMENDATION;
            case INTERVIEW -> Preference.INTERVIEW;
            case REQUIRED -> Preference.REQUIRED;
            case IN_APP_ONLY -> throw new IllegalStateException("서비스 안에서만 제공하는 알림입니다.");
        };
    }

    /** 전송 중 취소되거나 다른 작업이 이미 완료한 건에는 결과를 덮어쓰지 않는다. */
    public void finish(EmailDelivery.Claim claim, NotificationMail.Result result) {
        var delivery = deliveries.lock(claim.id()).orElse(null);
        var now = clock.instant();
        if (delivery == null || !delivery.owns(claim, now)) return;
        var change = result == NotificationMail.Result.ACCEPTED
                ? delivery.accepted(now) : delivery.fail(result.name());
        deliveries.save(claim.id(), change, now);
    }
}
