package baton.batonback.academy.application.command;

import baton.batonback.academy.application.query.AcademyLists;
import baton.batonback.academy.domain.AcademyRepository;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.Verification;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.notification.api.VerificationNotifications;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 운영자만 검수 신청서와 내부 메모를 열거나 결과를 기록할 수 있다. */
@Service
@RequiredArgsConstructor
public class AcademyReviewService {

    private final AcademyRepository repository;
    private final AcademyLists lists;
    private final AuditTrail audit;
    private final VerificationNotifications notices;
    private final Clock clock;

    /** 비공개 입력이 없는 목록만 조회한다. */
    @Transactional(readOnly = true)
    public Slice<AcademyLists.Ticket> queue(CurrentUser user, ReviewStatus status, UUID cursor, int size) {
        user.require("OPERATOR");
        return lists.queue(status, cursor, size);
    }

    /** 열람한 회차마다 원문 없는 감사 기록을 남긴다. */
    @Transactional
    public Detail open(CurrentUser user, UUID id) {
        UUID operator = user.require("OPERATOR");
        var review = repository.review(id);
        var academy = repository.get(review.academyId());
        record(operator, id, AuditTrail.Action.VIEW_PRIVATE);
        return new Detail(review, academy.rowVersion());
    }

    /** 같은 학원의 다른 회차 번호를 제공하며 각 회차의 원문 열람은 별도로 기록한다. */
    @Transactional
    public Slice<AcademyLists.Outcome> history(CurrentUser user, UUID id, UUID cursor, int size) {
        UUID operator = user.require("OPERATOR");
        var rows = lists.history(repository.review(id).academyId(), cursor, size);
        // 원장에게 안내한 사유가 포함되므로 이력 조회도 건별로 남긴다.
        rows.items().forEach(row -> record(operator, row.id(), AuditTrail.Action.VIEW_PRIVATE));
        return rows;
    }

    /** 신청 회차와 최신 학원 두 버전을 모두 확인한다. 알림이나 감사 저장이 실패해도 전부 되돌린다. */
    @Transactional
    public void decide(CurrentUser user, UUID id, long expected, long academyVersion, Verification.Decision decision) {
        UUID operator = user.require("OPERATOR");
        var review = repository.review(id);
        var academy = repository.get(review.academyId());
        academy.expect(academyVersion);
        var decided = review.decide(operator, expected, decision, clock.instant());
        repository.update(academy.reviewed(decided), clock.instant());
        repository.decide(decided);
        record(operator, id, AuditTrail.Action.REVIEW);
        notices.decided(academy.ownerId(), id);
    }

    /** 감사 목적과 처리 대상을 고정한다. */
    private void record(UUID actor, UUID id, AuditTrail.Action action) {
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.VERIFICATION_CASE, id, action,
                AuditTrail.Purpose.ACADEMY_VERIFICATION, AuditTrail.Result.SUCCESS));
    }

    /** 심사 전 확인해야 하는 신청 당시 사본과 현재 학원의 버전이다. */
    public record Detail(Verification review, long academyVersion) {}
}
