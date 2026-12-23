package baton.batonback.safety.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.ReportEvidence;
import baton.batonback.safety.domain.AbuseReport;
import baton.batonback.safety.domain.ReportRepository;
import java.time.Clock;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 신고 접수는 추천 유지, 상대방 이용 자격과 별개로 처리한다. */
@Service
@RequiredArgsConstructor
public class ReportIntake {

    private final ReportEvidence evidence;
    private final ReportRepository reports;
    private final AuditTrail audit;
    private final Clock clock;

    /** 신고자에게 서버가 접수한 번호만 반환한다. */
    public record Receipt(String reportNo) {}

    /** 회원이 보낸 대상 번호나 임의의 원문을 신고 증거로 사용하지 않는다. */
    @Transactional
    public Receipt submit(CurrentUser user, AbuseReport.Submission input) {
        boolean owner = "OWNER".equals(user.role());
        if (!owner) user.require("INSTRUCTOR");
        input.validate(owner);
        var previous = reports.previous(user.id(), input.requestId());
        if (previous.isPresent()) {
            previous.get().requireSame(input);
            return new Receipt("RPT-" + previous.get().number());
        }
        var facts = evidence.capture(user, input.caseId(), input.roundId());
        var now = clock.instant();
        var number = reports.nextNumber(now.atZone(ZoneId.of("Asia/Seoul")).getYear());
        var report = AbuseReport.submit(user.id(), input, facts.counterpart(), facts.job(), number, facts.snapshot(), now);
        reports.insert(report);
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.ABUSE_REPORT, report.id(),
                AuditTrail.Action.SUBMIT_REPORT, AuditTrail.Purpose.MEMBER_SAFETY, AuditTrail.Result.SUCCESS));
        return new Receipt("RPT-" + number);
    }
}
