package baton.batonback.matching.application.command;

import baton.batonback.academy.api.DisclosureAcademies;
import baton.batonback.account.api.DisclosureAccounts;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.query.DisclosureStatus;
import baton.batonback.matching.application.query.InterviewViews;
import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.matching.domain.matchcase.Disclosure;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import baton.batonback.matching.domain.matchcase.Disclosures;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 상태와 원문 조회에 같은 판단을 적용한다. 이 단계에서는 상대방 공개 항목의 값은 가져오지 않는다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class DisclosureAccess {

    private final InterviewViews views;
    private final RecommendationJobs jobs;
    private final DisclosureAccounts accounts;
    private final DisclosureAcademies schools;
    private final InterviewLock lock;
    private final Disclosures disclosures;
    private final Clock clock;

    /** 동일 트랜잭션에서 원문을 읽을 때만 사용하는 내부 식별자와 버전이다. */
    record Checked(DisclosureStatus status, Side side, MatchCase match, UUID academy, int academyVersion,
            int instructorVersion) {}

    /** 계정·학원·강사 프로필·매칭 순서로 고정한 뒤 최신 일정과 동의를 읽는다. */
    public Checked check(CurrentUser user, UUID id) {
        var viewer = Viewer.from(user);
        var parties = views.parties(id).filter(p -> user.id().equals(viewer.owner() ? p.owner() : p.instructor()))
                .orElseThrow(DisclosureAccess::hidden);
        var academy = jobs.academyOf(parties.job());
        var versions = accounts.lockVersions(parties.owner(), parties.instructor());
        var school = schools.lockVersion(parties.owner(), academy);
        var locked = lock.forDisclosure(user, parties);
        var match = locked.current().match();
        if (!match.owner().equals(parties.owner()) || !match.instructor().equals(parties.instructor())
                || !academy.equals(locked.academy())) throw hidden();

        var schedule = disclosures.schedule(id).orElseThrow(DisclosureAccess::hidden);
        var side = viewer.owner() ? Side.OWNER : Side.INSTRUCTOR;
        boolean complete = viewer.owner() ? versions.instructorComplete()
                : school.contactComplete() && (schedule.hasVenue() || school.hasAddress());
        var disclosure = new Disclosure(id, schedule.version(), schedule.confirmedSlot(), versions.owner(),
                versions.instructor(), school.value(), disclosures.active(id));
        var reading = locked.current().forReading(schedule, disclosure, side, complete, clock.instant());
        return new Checked(status(disclosure, side, reading), side, match, academy,
                school.value(), versions.instructor());
    }

    /** 두 번의 조회 사이에 정보 변경과 재동의가 모두 끝나도 이전 공개 묶음을 구별한다. */
    private DisclosureStatus status(Disclosure disclosure, Side side, Disclosure.Reading reading) {
        var consent = reading.consent();
        if (!reading.canView()) {
            return new DisclosureStatus(consent.myConsent(), consent.bothConsented(), false, null, null, null);
        }
        // 원장이 보는 강사 정보에는 장소가 없다. 강사에게만 장소 변경을 구분할 값을 준다.
        String venue = null;
        if (side == Side.INSTRUCTOR) {
            var history = disclosures.venueHistory(disclosure.caseId(), disclosure.slotId());
            venue = fingerprint("venue:" + disclosure.slotId() + ":" + history.confirmation() + ":" + history.changes());
        }
        var version = fingerprint(side + ":" + disclosure.consentId(Side.OWNER) + ":"
                + disclosure.consentId(Side.INSTRUCTOR) + ":" + venue);
        return new DisclosureStatus(true, true, true, reading.until(), version, venue);
    }

    /** 원문을 입력으로 사용하지 않으며 내부 동의·이력 번호와 횟수는 비교용 문자열로만 전달한다. */
    private static String fingerprint(String value) {
        try {
            var bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", failure);
        }
    }

    /** 다른 회원의 매칭과 존재하지 않는 매칭을 구별하지 않는다. */
    private static BusinessException hidden() {
        return new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
    }
}
