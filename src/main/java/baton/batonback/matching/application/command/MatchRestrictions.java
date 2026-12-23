package baton.batonback.matching.application.command;

import baton.batonback.account.api.AccountRestricted;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.BlockMatches;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 회원 간 연결을 끊을 때 매칭을 소유한 모듈에서만 일정과 동의를 변경한다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MatchRestrictions implements BlockMatches {

    private final HiringReview review;
    private final InterviewViews views;
    private final RecommendationInstructors instructors;
    private final MatchRepository matches;
    private final InterviewSchedules schedules;
    private final DisclosureEndings endings;
    private final MatchNotifications notifications;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 계정 ID만 일치하고 역할이 다른 요청도 거절한다. */
    @Override
    public Pair participants(CurrentUser user, UUID matchId) {
        var viewer = Viewer.from(user);
        return views.parties(matchId).filter(p -> user.id().equals(viewer.owner() ? p.owner() : p.instructor()))
                .map(p -> new Pair(p.owner(), p.instructor()))
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
    }

    /** 미리보기는 매칭을 변경하지 않고 실제 종료와 같은 시간 기준을 적용한다. */
    @Override
    public Impact preview(Pair pair) {
        int recommendations = 0;
        int interviews = 0;
        var now = clock.instant();
        for (var id : matches.restrictionTargets(pair.owner(), pair.instructor())) {
            var current = matches.current(id).orElseThrow();
            if (current.open()) recommendations++;
            else if (current.matched() && current.cancellable(schedules.current(id).orElseThrow(), now)) interviews++;
        }
        return new Impact(recommendations, interviews);
    }

    /** 차단 도중 같은 쌍의 다른 공고에 추천이 들어오는 것을 막는다. */
    @Override
    public void lock(Pair pair) {
        if (!instructors.lock(pair.instructor())) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
    }

    /** 양방향 모두 같은 순서로 매칭을 잠근다. */
    @Override
    public void end(Pair pair, UUID actor) {
        for (var id : matches.restrictionTargets(pair.owner(), pair.instructor())) {
            restrict(id, actor, End.BLOCKED);
        }
    }

    /** 모집·구직을 먼저 중지한 뒤 처리하므로 점검 도중 새 추천이 끼어들지 않는다. */
    @EventListener
    @Order(20)
    public void restrictAccount(AccountRestricted restriction) {
        for (var id : matches.restrictionTargets(restriction.member())) {
            restrict(id, restriction.member(), restriction.withdrawn() ? End.ACCOUNT_WITHDRAWN : End.SUSPENDED);
        }
    }

    /** 이미 시작한 면접과 결과는 남기되 채용 확정 뒤에도 양측의 공개 권한을 종료한다. */
    private void restrict(UUID id, UUID member, End reason) {
        var current = matches.lockCurrent(id).orElseThrow();
        var match = current.match();
        var schedule = current.matched() ? schedules.lock(id).orElseThrow() : null;
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        endings.end(match, reason == End.BLOCKED ? member : null, reason, now);
        if (reason != End.BLOCKED && match.instructor().equals(member) && current.matched()) {
            review.route(match, current.hiring(), now);
        }
        var peer = match.owner().equals(member) ? match.instructor() : match.owner();
        if (current.open()) {
            matches.endRecommendation(current, true, now);
            notifications.stopRequests(id, current.roundId(), now);
            notifications.ended(id, peer, current.roundId(), now);
        } else if (current.cancellable(schedule, now)) {
            matches.restrictInterview(id, current.roundId(), now);
            notifications.cancelled(id, peer, current.roundId(), now);
        } else {
            return;
        }
        events.publishEvent(new Vacancy(match.jobId()));
    }
}
