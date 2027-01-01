package baton.batonback.matching.application.command;

import baton.batonback.academy.api.DisclosureAcademies;
import baton.batonback.account.api.DisclosureAccounts;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.query.DisclosureStatus;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.Disclosure;
import baton.batonback.matching.domain.matchcase.Disclosure.Preview;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import baton.batonback.matching.domain.matchcase.Disclosure.Status;
import baton.batonback.matching.domain.matchcase.Disclosures;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 미리보기와 제출 모두 최신 자격을 다시 확인한다. 상대 원문은 반환하지 않는다. */
@Service
@Transactional
@RequiredArgsConstructor
public class DisclosureService {

    private static final String NOTICE = "면접을 위해 아래 내 정보를 상대에게 공개합니다. 양쪽 모두 동의한 뒤에만 볼 수 있습니다. "
            + "연락처를 직접 확인해 주세요. 일정이 바뀌면 다시 동의하며 장소만 바뀌면 기존 동의가 유지됩니다. "
            + "채용 확정 후 최대 7일간 열람할 수 있으며 차단·정지·탈퇴 시에는 즉시 중단됩니다.";

    private final InterviewViews views;
    private final RecommendationJobs jobs;
    private final DisclosureAcademies schools;
    private final DisclosureAccounts accounts;
    private final InterviewLock lock;
    private final DisclosureAccess access;
    private final InterviewSchedules schedules;
    private final Disclosures disclosures;
    private final AuditTrail audit;
    private final MatchNotifications notifications;
    private final Clock clock;

    /** 당사자에 따라 필드 자체를 구분한다. */
    public sealed interface Information permits School, Teacher {}

    /** 공개 예정인 학원 정보다. 원장 개인 연락처는 조회하지 않는다. */
    public record School(String academyName, String academyContact, String venue) implements Information {

        /** 실제 학원 정보를 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "School[가림]";
        }
    }

    /** 강사가 입력한 본인 정보다. */
    public record Teacher(String name, String phone) implements Information {

        /** 실제 회원 정보를 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "Teacher[가림]";
        }
    }

    /** 화면에는 본인 값만 표시하고 제출 시에는 값이 빠진 확인 정보만 받는다. */
    public record Review(Information own, boolean complete, Preview preview, Status status,
            String notice, List<String> counterpartFields) {}

    /** 이 요청에서만 유효한 잠금과 현재 동의 판단 기준이다. */
    private record Context(InterviewLock.Locked locked, Side side, Disclosure disclosure) {}

    /** 정보가 아직 비어 있으면 본인 등록 화면으로 안내할 수 있게 한다. */
    public Review preview(CurrentUser user, UUID id) {
        return review(user, acquire(user, id));
    }

    /** 면접 진행 후에는 원문 열람 자격만 확인하며 새 동의나 원문 열람 감사를 만들지 않는다. */
    public DisclosureStatus status(CurrentUser user, UUID id) {
        return access.check(user, id).status();
    }

    /** 같은 일정과 입력을 다시 확인하고, 두 번째 동의에서만 공개 가능 알림을 만든다. */
    public Status consent(CurrentUser user, UUID id, Preview seen) {
        var context = acquire(user, id);
        var review = review(user, context);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var consent = context.disclosure().agree(context.side(), seen, review.preview(), review.complete(), now);
        if (consent.isEmpty()) return review.status();

        var saved = consent.orElseThrow();
        disclosures.add(saved);
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.DISCLOSURE_CONSENT, saved.id(),
                AuditTrail.Action.AGREE, AuditTrail.Purpose.INTERVIEW_DISCLOSURE, AuditTrail.Result.SUCCESS));
        var peer = context.side() == Side.OWNER ? Side.INSTRUCTOR : Side.OWNER;
        boolean ready = context.disclosure().status(peer).myConsent();
        if (ready) {
            var match = context.locked().current().match();
            audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.INTERVIEW, id,
                    AuditTrail.Action.DISCLOSURE_READY, AuditTrail.Purpose.INTERVIEW_DISCLOSURE, AuditTrail.Result.SUCCESS));
            notifications.interview(id, saved.id(), match.owner(), InterviewNotice.DISCLOSURE_READY, now);
            notifications.interview(id, saved.id(), match.instructor(), InterviewNotice.DISCLOSURE_READY, now);
        }
        return new Status(true, ready);
    }

    /** 원장은 확정 시간 전까지 장소만 바꿀 수 있다. 강사에게는 변경 사실만 알린다. */
    public Review relocate(CurrentUser user, UUID id, int version, UUID slot, long venueVersion,
            int academyVersion, String venue) {
        user.require("OWNER");
        var context = acquire(user, id);
        var locked = context.locked();
        if (context.disclosure().academyVersion() != academyVersion || disclosures.venueVersion(id) != venueVersion) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        if ((venue == null || venue.isBlank()) && blank(schools.own(user, locked.academy()).address())) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var next = locked.current().relocate(locked.schedule(), version, slot, venue, now);
        if (!next.equals(locked.schedule())) {
            var event = schedules.update(id, next, user.id(), InterviewSchedule.Event.INTERVIEW_PLACE_CHANGED, now);
            audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.INTERVIEW, id,
                    AuditTrail.Action.CHANGE_VENUE, AuditTrail.Purpose.INTERVIEW_SCHEDULING, AuditTrail.Result.SUCCESS));
            notifications.interview(id, event, locked.current().match().instructor(), InterviewNotice.INTERVIEW_PLACE_CHANGED, now);
        }
        var updated = new InterviewLock.Locked(locked.current(), next, locked.academy());
        return review(user, new Context(updated, context.side(), context.disclosure()));
    }

    /** 정보 변경은 원본 저장 후 매칭을 잠근다. 여기서도 원본부터 고정해 역순 대기를 피한다. */
    private Context acquire(CurrentUser user, UUID id) {
        var viewer = Viewer.from(user);
        var row = views.active(viewer, id, null, 1).stream().findFirst()
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var academy = jobs.academyOf(row.job());
        var versions = accounts.lockVersions(row.owner(), row.instructor());
        var schoolVersion = schools.lockVersion(row.owner(), academy);
        var locked = lock.acquire(user, id);
        var match = locked.current().match();
        if (!academy.equals(locked.academy()) || !row.owner().equals(match.owner())
                || !row.instructor().equals(match.instructor())) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        var disclosure = locked.current().disclosure(locked.schedule(), versions.owner(), versions.instructor(),
                schoolVersion.value(), disclosures.active(id));
        return new Context(locked, viewer.owner() ? Side.OWNER : Side.INSTRUCTOR, disclosure);
    }

    /** 원장과 강사가 상대방의 원문이나 정보 버전을 받지 않도록 본인의 값만 조합한다. */
    private Review review(CurrentUser user, Context context) {
        var disclosure = context.disclosure();
        var side = context.side();
        long revision = disclosures.revision(disclosure.caseId(), side);
        var status = disclosure.status(side);
        if (side == Side.INSTRUCTOR) {
            var info = accounts.own(user);
            return new Review(new Teacher(info.name(), info.phone()), !blank(info.name()) && !blank(info.phone()),
                    disclosure.preview(side, revision, null), status, NOTICE, side.counterpartFields());
        }
        var academy = schools.own(user, context.locked().academy());
        var place = context.locked().schedule().venue();
        if (blank(place)) place = academy.address();
        var own = new School(academy.name(), academy.contact(), place);
        var complete = !blank(academy.name()) && !blank(academy.contact()) && !blank(place);
        var preview = disclosure.preview(side, revision, disclosures.venueVersion(disclosure.caseId()));
        return new Review(own, complete, preview, status, NOTICE, side.counterpartFields());
    }

    /** null과 공백뿐인 값은 확인할 수 없는 정보다. */
    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
