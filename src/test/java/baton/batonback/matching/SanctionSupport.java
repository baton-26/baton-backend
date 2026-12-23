package baton.batonback.matching;

import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.application.command.ReportIntake;
import baton.batonback.safety.application.command.ReportReview;
import baton.batonback.safety.domain.AbuseReport;
import baton.batonback.safety.domain.Review;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** 실제 접수와 운영자 검토를 통해서만 제재 상태를 준비한다. */
abstract class SanctionSupport extends HiringSupport {

    @Autowired protected ReportIntake intake;
    @Autowired protected ReportReview review;
    protected CurrentUser operator;

    /** 테스트마다 다른 운영자를 만든다. */
    @BeforeEach
    void prepareOperator() {
        operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
    }

    /** 신고한 회원은 매칭의 상대만 지목한다. */
    protected UUID submit(CurrentUser reporter) {
        var round = db.queryForObject("select id from match_round where case_id=? order by round_no desc limit 1",
                UUID.class, id);
        var input = new AbuseReport.Submission(UUID.randomUUID(), id, round, AbuseReport.Category.OTHER,
                AbuseReport.Type.HARASSMENT, "불쾌한 연락");
        intake.submit(reporter, input);
        return db.queryForObject("select id from abuse_report where request_id=?", UUID.class, input.requestId());
    }

    /** 내부 기록과 공개 답변을 서로 다른 값으로 만든다. */
    protected Review.Decision decision(Review.Action action) {
        return new Review.Decision(action, "비공개 처리 근거", "검토를 완료했습니다.", "내부 메모");
    }

    /** 검토를 시작하고 확정된 신고의 ID를 반환한다. */
    protected UUID resolve(CurrentUser reporter, Review.Action action) {
        var report = submit(reporter);
        review.start(operator, report, 0);
        review.resolve(operator, report, 1, decision(action));
        return report;
    }

    /** 계정 상태를 실제 DB에서 확인한다. */
    protected String state(UUID member) {
        return db.queryForObject("select status from account where id=?", String.class, member);
    }

    /** 강사의 구직 재개 여부는 계정 상태와 별개로 확인한다. */
    protected String searchStatus() {
        return db.queryForObject("select search_status from instructor_profile where account_id=?", String.class, teacher);
    }
}
