package baton.batonback.matching.application.command;

import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchCase.Action;
import baton.batonback.matching.domain.matchcase.MatchCase.Current;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 최신 회차를 기준으로 응답과 종료, 이력과 알림을 한 트랜잭션에서 처리한다. */
@Service
@RequiredArgsConstructor
public class RecommendationResponses {

    private final MatchRepository matches;
    private final InterviewSchedules schedules;
    private final DisclosureEndings endings;
    private final RecommendationInstructors instructors;
    private final RecommendationAccess access;
    private final MatchNotifications notifications;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 본인이 제출한 값과 매칭 상태만 노출한다. */
    public record Result(UUID id, UUID roundId, Intent myIntent, MatchCase.State state) {}

    /** 늦은 새 응답은 만료를 먼저 커밋한 뒤 컨트롤러가 409로 응답할 수 있게 빈 결과를 반환한다. */
    @Transactional
    public Optional<Result> respond(CurrentUser user, UUID id, UUID roundId, Intent intent) {
        var current = lockParticipant(user, id);
        var match = current.match();
        if (!access.allowed(match, clock.instant())) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);

        // 잠금을 기다리고 자격을 검사하는 사이에도 기한이 지날 수 있다.
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var change = current.respond(roundId, user.id(), intent, now);
        if (change.action() != Action.REPLAY) apply(current, change, now);
        if (change.action() == Action.EXPIRED && current.choice(user.id()) != intent) return Optional.empty();
        return Optional.of(new Result(id, roundId, intent, change.state()));
    }

    /** 후보를 읽은 뒤 이어진 응답·재추천을 덮어쓰지 않도록 최신 회차를 잠그고 대조한다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean checkDeadline(UUID id, UUID roundId) {
        var current = matches.lockCurrent(id).orElse(null);
        if (current == null) return false;
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!current.open() || !current.roundId().equals(roundId)) {
            // 점검 대상을 읽은 뒤 회차가 교체됐다면 지난 회차의 발송 대기만 취소한다.
            notifications.stopRequests(id, roundId, now);
            return false;
        }
        if (now.isBefore(current.expiresAt())) {
            if (!ResponseWindow.reminderDue(current.sentAt(), current.expiresAt(), now)) return false;
            if (!access.allowed(current.match(), now)) return false;
            // 자격 확인 중에 기한이 지나면 안내 대신 종료한다.
            now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        }
        if (current.due(now)) {
            apply(current, current.expire(now), now);
            return true;
        }
        return remind(current, now);
    }

    /** 미응답자 전원에게 한 트랜잭션에서 안내하고, 이미 저장한 안내는 반복하지 않는다. */
    private boolean remind(Current current, Instant now) {
        var match = current.match();
        var emailAt = ResponseWindow.reminderEmailAt(now, current.expiresAt());
        boolean created = false;
        for (var recipient : new UUID[]{match.owner(), match.instructor()}) {
            if (current.choice(recipient) == null
                    && notifications.remind(match.id(), current.roundId(), recipient, now, emailAt)) {
                created = true;
            }
        }
        return created;
    }

    /** 제3자를 먼저 걸러내고 학원 제외와 동일하게 강사 프로필, 매칭 순서로 잠근다. */
    private Current lockParticipant(CurrentUser user, UUID id) {
        if (!user.role().equals("OWNER") && !user.role().equals("INSTRUCTOR")) {
            throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        }
        var teacher = matches.participantInstructor(id, user.id())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        if (!instructors.lock(teacher)) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var current = matches.lockCurrent(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        user.require(user.id().equals(current.match().owner()) ? "OWNER" : "INSTRUCTOR");
        return current;
    }

    /** 강사 프로필을 잠근 제외 처리와 같은 트랜잭션에서 조율 시작 직후의 면접도 확인한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void exclude(UUID id) {
        var current = matches.lockCurrent(id).orElseThrow();
        var schedule = current.matched() ? schedules.current(id).orElse(null) : null;
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // 시작한 면접과 결과는 보존하되 이후의 정보 공개는 차단한다.
        if (current.matched() || "HIRED".equals(current.closeReason())) {
            endings.end(current.match(), null, End.ACADEMY_EXCLUDED, now);
        }
        if (!current.open() && (schedule == null || current.hiringOutcome() != null || !schedule.canCancel(now))) return;
        apply(current, current.exclude(now), now);
    }

    /** 종료가 실제로 커밋된 뒤에만 기존 추천 작업자가 빈자리를 확인한다. */
    private void apply(Current current, MatchCase.Change change, Instant now) {
        var match = current.match();
        var round = current.roundId();
        matches.apply(current, change, now);
        switch (change.action()) {
            case WAITING -> notifications.answered(match.id(), round, change.actor(), now);
            case MATCHED -> notifications.matched(match.id(), round, match.owner(), match.instructor(), now);
            case DECLINED, EXPIRED, EXCLUDED -> {
                notifications.stopRequests(match.id(), round, now);
                for (var recipient : new UUID[]{match.owner(), match.instructor()}) {
                    if (!recipient.equals(change.actor())) notifications.ended(match.id(), recipient, round, now);
                }
                events.publishEvent(new Vacancy(match.jobId()));
            }
            case CANCELLED -> {
                notifications.cancelled(match.id(), match.owner(), round, now);
                events.publishEvent(new Vacancy(match.jobId()));
            }
            case REPLAY -> throw new IllegalStateException("중복 요청은 저장하지 않습니다.");
        }
    }

    /** 조건 저장 중 잠근 회차도 정기 만료와 동일한 이력과 알림을 남긴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void expireLocked(Current current, Instant now) {
        apply(current, current.expire(now), now);
    }
}
