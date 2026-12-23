package baton.batonback.matching.application.command;

import baton.batonback.matching.application.command.ConditionPlan.Item;
import baton.batonback.matching.domain.matchcase.MatchCase.Side;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 확인이 끝난 최신 계획을 저장한다. 실패하면 원본 공고나 프로필 수정도 롤백된다. */
@Component
@RequiredArgsConstructor
class ApplyConditions {

    private final MatchRepository matches;
    private final MatchNotifications notifications;
    private final RecommendationResponses responses;
    private final InterviewConditions interviews;

    /** 건수 대신 매칭·회차·일정과 변경안 전체가 일치해야 저장한다. */
    void apply(ConditionPlan plan, Side side, String confirmation, boolean required) {
        if ((required || confirmation != null) && !plan.confirmation().equals(confirmation)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        for (var item : plan.items()) {
            switch (item.impact().action()) {
                case EXPIRE -> responses.expireLocked(item.current(), plan.at());
                case RECONFIRM -> replace(item, side, plan.at());
                case END -> end(item, plan.at());
                case KEEP, CANCEL -> interviews.apply(item, side, plan.at());
            }
        }
    }

    /** 직전 희망을 옮길 때도 상대의 의사는 반드시 새로 받는다. */
    private void replace(Item item, Side side, Instant now) {
        var current = item.current();
        var match = current.match();
        var candidate = item.after();
        var until = item.impact().expiresAt();
        var window = new ResponseWindow(now, ResponseWindow.reminderEmailAt(now, until), until);
        var replacement = current.reconfirm(side, candidate.job().version(), candidate.instructor().version(),
                RankedCandidate.snapshot(candidate), candidate.comparison().grade().orElseThrow(), window);
        matches.replace(replacement);
        notifications.stopRequests(match.id(), current.roundId(), now);
        var peer = side == Side.OWNER ? match.instructor() : match.owner();
        notifications.reconfirm(match.id(), replacement.next().round().id(), peer, now, window.emailAt());
    }

    /** 기존 종료 기록을 보존하고 빈자리는 커밋 이후에만 다시 찾는다. */
    private void end(Item item, Instant now) {
        var current = item.current();
        var match = current.match();
        matches.endRecommendation(current, item.restricted(), now);
        notifications.stopRequests(match.id(), current.roundId(), now);
        for (var recipient : List.of(match.owner(), match.instructor())) {
            if (item.restricted()) notifications.ended(match.id(), recipient, current.roundId(), now);
            else notifications.conditionEnded(match.id(), current.roundId(), recipient, now);
        }
    }
}
