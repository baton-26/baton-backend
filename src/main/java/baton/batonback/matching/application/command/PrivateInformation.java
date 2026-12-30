package baton.batonback.matching.application.command;

import baton.batonback.academy.api.DisclosureAcademies;
import baton.batonback.account.api.DisclosureAccounts;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.command.DisclosureService.Information;
import baton.batonback.matching.application.command.DisclosureService.School;
import baton.batonback.matching.application.command.DisclosureService.Teacher;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import baton.batonback.matching.domain.matchcase.Disclosures;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 당사자 열람을 허가한 경우에만 원문을 가져온다. 거부 감사도 실제로 커밋한다. */
@Service
@RequiredArgsConstructor
public class PrivateInformation {

    private final TransactionTemplate transactions;
    private final InterviewViews views;
    private final RecommendationJobs jobs;
    private final DisclosureAcademies schools;
    private final DisclosureAccounts accounts;
    private final InterviewLock lock;
    private final Disclosures disclosures;
    private final AuditTrail audit;
    private final Clock clock;

    /** 허용 감사까지 커밋한 후에만 값을 내보낸다. DB 오류는 거부로 바꾸지 않는다. */
    public Information read(CurrentUser user, UUID id) {
        try {
            return transactions.execute(status -> {
                var result = authorized(user, id);
                recordAccess(user, id, AuditTrail.Result.SUCCESS);
                return result;
            });
        } catch (BusinessException denied) {
            // 잠금 중 발견한 자격 상실로 원래 트랜잭션이 롤백된 뒤에 거부 사실만 저장한다.
            transactions.executeWithoutResult(status -> recordAccess(user, id, AuditTrail.Result.DENIED));
            if (denied.errorCode() == CommonErrorCode.AUTH_FORBIDDEN) throw denied;
            throw hidden();
        }
    }

    /** 미리보기와 동일한 순서로 원본부터 잠그고 마지막에 두 동의와 현재 일정을 대조한다. */
    private Information authorized(CurrentUser user, UUID id) {
        var viewer = Viewer.from(user);
        var parties = views.parties(id).filter(p -> user.id().equals(viewer.owner() ? p.owner() : p.instructor()))
                .orElseThrow(PrivateInformation::hidden);
        var academy = jobs.academyOf(parties.job());
        var versions = accounts.lockVersions(parties.owner(), parties.instructor());
        int version = schools.lockVersion(parties.owner(), academy);
        var locked = lock.acquire(user, id);
        var match = locked.current().match();
        if (!match.owner().equals(parties.owner()) || !match.instructor().equals(parties.instructor())
                || !academy.equals(locked.academy())) throw hidden();

        var disclosure = locked.current().forReading(locked.schedule(), versions.owner(), versions.instructor(),
                version, disclosures.active(id), clock.instant());
        var side = viewer.owner() ? Side.OWNER : Side.INSTRUCTOR;
        if (!disclosure.status(side).bothConsented()) throw hidden();
        if (viewer.owner()) {
            var teacher = accounts.disclosed(match.instructor(), versions.instructor());
            if (missing(teacher.name()) || missing(teacher.phone())) throw hidden();
            return new Teacher(teacher.name(), teacher.phone());
        }
        var school = schools.disclosed(match.owner(), academy, version);
        var venue = locked.schedule().venue();
        if (missing(venue)) venue = school.address();
        if (missing(school.name()) || missing(school.contact()) || missing(venue)) throw hidden();
        return new School(school.name(), school.contact(), venue);
    }

    /** 일부 항목만 채워진 경우에도 묶음 전체를 숨긴다. */
    private static boolean missing(String value) {
        return value == null || value.isBlank();
    }

    /** 동의 유무와 매칭 존재 여부를 오류로 구별할 수 없게 한다. */
    private static BusinessException hidden() {
        return new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
    }

    /** 면접 식별자와 열람 결과만 기록한다. */
    private void recordAccess(CurrentUser user, UUID id, AuditTrail.Result result) {
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.INTERVIEW, id, AuditTrail.Action.VIEW_PRIVATE,
                AuditTrail.Purpose.INTERVIEW_DISCLOSURE, result));
    }
}
