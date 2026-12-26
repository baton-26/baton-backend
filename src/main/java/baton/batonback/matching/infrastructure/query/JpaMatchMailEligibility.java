package baton.batonback.matching.infrastructure.query;

import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.InterviewSchedules;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.notification.api.MatchMailEligibility;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 매칭 변경 없이 추천·면접·채용 요청이 발송할 시점에도 유효한지 확인한다. */
@Repository
@RequiredArgsConstructor
class JpaMatchMailEligibility implements MatchMailEligibility {

    private final MatchRepository matches;
    private final InterviewSchedules schedules;
    private final EntityManager em;

    /** 발송 예정 시각을 기준으로 정기 만료 처리가 늦어진 경우까지 걸러 낸다. */
    @Override
    public Optional<Instant> eligibleAt(UUID matchId, UUID recipient, String kind, String eventKey, Instant at) {
        var current = matches.current(matchId).orElse(null);
        if (current == null || !eventKey.startsWith(kind + ":")) return Optional.empty();
        var match = current.match();
        boolean owner = match.owner().equals(recipient);
        if (!owner && !match.instructor().equals(recipient)) return Optional.empty();

        var reference = eventKey.substring(kind.length() + 1);
        if (kind.equals("NEW_MATCH") || kind.equals("RECONFIRM_REQUEST") || kind.equals("RESPONSE_DUE_SOON")) {
            if (!current.open() || current.choice(recipient) != null
                    || !reference.equals(current.roundId().toString())) return Optional.empty();
            return Optional.ofNullable(ResponseWindow.reminderEmailAt(at, current.expiresAt()));
        }
        if (kind.equals("HIRING_CONFIRM_REQUEST")) {
            var hiring = current.hiring();
            return !owner && current.matched() && hiring.awaitingAnswer() && at.isBefore(hiring.dueAt())
                    ? Optional.of(at) : Optional.empty();
        }
        return schedules.current(matchId)
                .filter(schedule -> valid(current, schedule, owner, kind, reference, at))
                .map(schedule -> at);
    }

    /** 취소 안내는 실제 취소된 면접에서만, 그 밖의 안내는 현재 일정이 살아 있을 때만 허용한다. */
    private boolean valid(MatchCase.Current current, InterviewSchedule schedule, boolean owner,
            String kind, String reference, Instant at) {
        var id = current.match().id();
        if (kind.equals("INTERVIEW_CANCELLED") || kind.equals("INTERVIEW_CONDITION_CANCELLED")) {
            // 차단·학원 제외에 의한 취소는 진행 이력 대신 성사된 추천 회차 번호가 사건 키다.
            return current.match().state() == MatchCase.State.CLOSED && "CANCELLED".equals(schedule.state())
                    && (reference.equals(current.roundId().toString())
                        || sameSchedule(id, reference, kind, schedule));
        }
        if (!current.cancellable(schedule, at)) return false;
        var version = schedule.version();
        var scheduling = "SCHEDULING".equals(schedule.state());
        var choice = schedule.effectiveSelection(at);
        return switch (kind) {
            case "SLOT_SELECT_REQUEST" -> !owner && scheduling && choice == null && !schedule.needsProposal(at)
                    && reference.equals(id + ":" + version);
            case "SLOT_REPROPOSE_REQUEST" -> owner && schedule.expired(at)
                    && reference.equals(id + ":" + version);
            case "SLOT_SELECTED" -> owner && scheduling && choice != null
                    && sameSchedule(id, reference, kind, schedule);
            case "INTERVIEW_CONFIRMED", "INTERVIEW_PLACE_CHANGED" -> !scheduling
                    && sameSchedule(id, reference, kind, schedule);
            case "OTHER_SLOTS_REQUESTED", "INTERVIEW_RESCHEDULED" -> scheduling && schedule.slots().isEmpty()
                    && sameSchedule(id, reference, kind, schedule);
            case "CONDITION_CHANGE_NOTICE" -> sameSchedule(id, reference, kind, schedule);
            default -> false;
        };
    }

    /** 미진행 후 재조율한 이력에는 변경 전 회차가 남는다. 원문이나 장소를 조회하지 않는다. */
    private boolean sameSchedule(UUID match, String event, String kind, InterviewSchedule schedule) {
        var version = schedule.version();
        UUID eventId;
        try {
            eventId = UUID.fromString(event);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
        return em.createNativeQuery("""
                select 1 from progress_event where id=:event and case_id=:match and (
                    (event_type=:kind and details->>'scheduleVersion'=:version
                        and (event_type<>'SLOT_SELECTED' or details->>'slotId'=:slot))
                    or (:kind='INTERVIEW_RESCHEDULED' and event_type='INTERVIEW_ATTENDANCE'
                        and details->>'next'='RESCHEDULE' and details->>'scheduleVersion'=:previous))
                """).setParameter("match", match).setParameter("event", eventId).setParameter("kind", kind)
                .setParameter("slot", String.valueOf(schedule.selectedSlotId()))
                .setParameter("version", Integer.toString(version)).setParameter("previous", Integer.toString(version - 1))
                .getSingleResultOrNull() != null;
    }
}
