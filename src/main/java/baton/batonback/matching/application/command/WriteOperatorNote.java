package baton.batonback.matching.application.command;

import baton.batonback.account.api.RecommendationAccounts;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.job.api.OperatorJobs;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.query.InterviewAccess;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.matching.domain.operation.OperatorNote;
import baton.batonback.matching.domain.operation.OperatorNotes;
import baton.batonback.notification.api.OperatorNotifications;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.ConnectionRestrictions;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 운영 기록과 감사, 수신자별 서비스 내 알림을 함께 저장한다. */
@Service
@RequiredArgsConstructor
public class WriteOperatorNote {

    private final OperatorNotes notes;
    private final OperatorJobs jobs;
    private final RecommendationJobs openings;
    private final RecommendationAccounts accounts;
    private final ConnectionRestrictions restrictions;
    private final MatchRepository matches;
    private final InterviewViews interviews;
    private final InterviewAccess access;
    private final OperatorNotifications notifications;
    private final AuditTrail audit;
    private final Clock clock;

    /** 재전송 시에는 이력과 알림을 다시 만들지 않고 최초 영수증만 반환한다. */
    @Transactional
    public OperatorNote.Receipt write(CurrentUser user, OperatorNote note) {
        var actor = user.require("OPERATOR");
        var previous = notes.previous(actor, note);
        if (previous.isPresent()) return previous.get();

        var target = note.target();
        boolean job = target.jobRequestId() != null;
        var recipients = job ? jobRecipients(note) : matchRecipients(note);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var receipt = notes.append(actor, note, recipients, now);
        audit.record(new AuditTrail.Event(actor, job ? AuditTrail.Target.JOB_REQUEST : AuditTrail.Target.MATCH_CASE,
                target.id(), note.isNotice() ? AuditTrail.Action.SEND_OPERATOR_NOTICE : AuditTrail.Action.ADD_INTERNAL_MEMO,
                AuditTrail.Purpose.MATCH_MANAGEMENT, AuditTrail.Result.SUCCESS));
        for (var recipient : recipients) {
            notifications.send(recipient, receipt.id(), target.jobRequestId(), target.caseId(), now);
        }
        return receipt;
    }

    /** 학원 재검수 중에도 모집 중인 공고의 원장에게 안내할 수 있다. */
    private List<UUID> jobRecipients(OperatorNote note) {
        var id = note.target().jobRequestId();
        UUID owner = note.isNotice() ? jobs.noticeOwner(id, note.message()) : null;
        if (!openings.share(id) || jobs.findOpen(id, clock.instant()).isEmpty()) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        if (!note.isNotice()) return List.of();
        if (!accounts.activeOwner(owner) || !restrictions.suspended(List.of(owner), clock.instant()).isEmpty()) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return List.of(owner);
    }

    /** 학원 확인 후 매칭을 잠그고 새 안내가 종료·제외·차단된 관계에 전달되지 않게 한다. */
    private List<UUID> matchRecipients(OperatorNote note) {
        var id = note.target().caseId();
        var parties = interviews.parties(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        if (!note.isNotice()) return List.of();
        var owner = jobs.noticeOwner(parties.job(), note.message());
        var current = matches.lockCurrent(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var match = current.match();
        if (match.state() == MatchCase.State.CLOSED || !owner.equals(match.owner())
                || !parties.instructor().equals(match.instructor()) || !parties.job().equals(match.jobId())
                || access.approvedAcademy(match, clock.instant()) == null) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return List.of(match.owner(), match.instructor());
    }
}
