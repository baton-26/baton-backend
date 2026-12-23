package baton.batonback.matching.application.command;

import baton.batonback.account.api.InstructorAccounts;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.matching.domain.matchcase.HiringRecords;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.notification.api.MatchNotifications;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 답할 수 없는 강사의 무응답을 동의로 해석하지 않고 운영자 검토로 전환한다. */
@Component
@RequiredArgsConstructor
class HiringReview {

    private final InstructorAccounts accounts;
    private final HiringRecords records;
    private final MatchNotifications notifications;

    /** 이용 제한 전후에 보고된 채용과 자동 확정 직전 검사를 모두 같은 기준으로 처리한다. */
    public Hiring route(MatchCase match, Hiring hiring, Instant now) {
        if (!hiring.awaitingAnswer() || accounts.active(match.instructor())) return hiring;
        var review = hiring.requireReview();
        var event = records.requireReview(match.id(), review, now);
        notifications.interview(match.id(), event, match.owner(),
                MatchNotifications.InterviewNotice.HIRING_REVIEW_REQUIRED, now);
        return review;
    }
}
