package baton.batonback.matching.application.command;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.matching.application.query.InterviewAccess;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 후보 제시와 만료 처리를 같은 매칭 잠금으로 직렬화한다. */
@Service
@RequiredArgsConstructor
public class InterviewProposals {

    private final MatchRepository matches;
    private final InterviewSchedules schedules;
    private final RecommendationInstructors instructors;
    private final InterviewAccess access;
    private final OwnedAcademies academies;
    private final MatchNotifications notifications;
    private final Clock clock;

    /** 시간순으로 정리한 후보 ID와 실제 저장된 회차만 돌려준다. */
    public record Result(UUID id, int scheduleVersion, List<UUID> slotIds) {}

    /** 학원 제외와 같은 순서로 잠근다. 장소·후보·이력·강사의 알림은 함께 성공해야 한다. */
    @Transactional
    public Result propose(CurrentUser user, UUID id, int version, List<Time> times, String venue) {
        var owner = user.require("OWNER");
        var teacher = matches.participantInstructor(id, owner)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        if (!instructors.lock(teacher)) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var current = matches.lockCurrent(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var match = current.match();
        if (!owner.equals(match.owner())) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var academy = access.approvedAcademy(match, clock.instant());
        if (academy == null) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        var schedule = schedules.current(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));

        // 비어 있는 장소는 해당 공고의 학원 주소를 참조한다. 주소를 후보마다 복사하지 않는다.
        if (venue == null || venue.isBlank()) {
            var address = academies.interviewAddress(owner, academy);
            if (address == null || address.isBlank()) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var proposal = current.propose(schedule, version, times, venue, now);
        if (!proposal.equals(schedule)) {
            schedules.save(match, proposal, now);
            notifications.selectSlot(id, proposal.version(), teacher, now);
        }
        return new Result(id, proposal.version(), proposal.slots().stream().map(slot -> slot.id()).toList());
    }

    /** 점검 대상 선별 뒤 확정·취소·재제시되었거나 자격이 사라진 면접에는 알리지 않는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean checkExpiry(UUID id, int expectedVersion) {
        var current = matches.lockCurrent(id).orElse(null);
        if (current == null || !current.matched()) return false;
        var schedule = schedules.current(id).orElse(null);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (schedule == null || schedule.version() != expectedVersion || !schedule.expired(now)) return false;
        var match = current.match();
        if (access.approvedAcademy(match, now) == null) return false;
        if (!schedules.recordExpiry(id, expectedVersion, now)) return false;
        notifications.requestNewSlots(id, expectedVersion, match.owner(), now);
        return true;
    }
}
