package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 매칭에 속한 면접의 현재 일정이다. 장소가 비어 있으면 해당 학원의 주소를 사용한다. */
public record InterviewSchedule(String state, int version, String venue, List<Slot> slots,
        UUID selectedSlotId, Instant instructorConfirmedAt, Instant ownerConfirmedAt, Instant firstConfirmedAt,
        Attendance.Status heldStatus) {

    /** 아직 진행 기록이 없는 일정이다. */
    public InterviewSchedule(String state, int version, String venue, List<Slot> slots,
            UUID selectedSlotId, Instant instructorConfirmedAt, Instant ownerConfirmedAt, Instant firstConfirmedAt) {
        this(state, version, venue, slots, selectedSlotId, instructorConfirmedAt, ownerConfirmedAt, firstConfirmedAt, null);
    }

    /** 원장에게서 새 후보를 받은 직후에는 선택이 없다. */
    public InterviewSchedule(String state, int version, String venue, List<Slot> slots) {
        this(state, version, venue, slots, null, null, null, null);
    }

    /** 진행 이력으로 남길 일정 변경 종류다. */
    public enum Event { SLOT_SELECTED, OTHER_SLOTS_REQUESTED, INTERVIEW_CONFIRMED,
        INTERVIEW_RESCHEDULED, INTERVIEW_CANCELLED, INTERVIEW_PLACE_CHANGED }

    /** 화면에 표시했던 세 값을 모두 비교해 강사의 선택과 원장의 확정이 덮이지 않게 한다. */
    public record Seen(int version, String state, UUID selectedSlotId) {}

    private static final int SLOT_COUNT = 3;
    private static final int HALF_HOUR_SECONDS = 30 * 60;

    /** 요청 순서가 달라도 같은 후보를 알아보도록 시간순으로 유지한다. */
    public InterviewSchedule {
        slots = slots.stream().sorted(Comparator.comparing(slot -> slot.time().startAt())).toList();
    }

    /** 후보의 두 시각은 모두 정각 또는 30분이어야 한다. */
    public record Time(Instant startAt, Instant endAt) {

        /** 정렬 전에 잘못된 시각과 30분 미만의 구간을 거부한다. */
        public Time {
            if (!aligned(startAt) || !aligned(endAt)
                    || endAt.getEpochSecond() - startAt.getEpochSecond() < HALF_HOUR_SECONDS) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
        }

        /** 분 외의 초와 소수점 이하 값도 확인한다. */
        private static boolean aligned(Instant time) {
            return time != null && time.getNano() == 0 && time.getEpochSecond() % HALF_HOUR_SECONDS == 0;
        }
    }

    /** 시작하는 순간부터 강사가 선택할 수 없는 후보다. */
    public record Slot(UUID id, Time time) {

        /** 별도 만료 작업을 기다리지 않고 현재 시각을 비교한다. */
        public boolean upcoming(Instant now) {
            return now.isBefore(time.startAt());
        }
    }

    /** 이전 회차에 남아 있는 확인 시각이나 후보 번호로 공개하지 않는다. */
    boolean hasConfirmedSlot() {
        return selectedSlotId != null && ownerConfirmedAt != null && instructorConfirmedAt != null
                && slots.stream().anyMatch(s -> s.id().equals(selectedSlotId));
    }

    /** 확정 전에 시작한 선택은 효력을 잃는다. 남은 후보는 점검 작업을 기다리지 않고 선택할 수 있다. */
    public UUID effectiveSelection(Instant now) {
        if (selectedSlotId == null || !"SCHEDULING".equals(state)) return selectedSlotId;
        return slots.stream().anyMatch(slot -> slot.id().equals(selectedSlotId) && slot.upcoming(now))
                ? selectedSlotId : null;
    }

    /** 현재 제시된 후보 하나를 선택한다. 유효한 선택을 다른 후보로 덮어쓰지 않는다. */
    InterviewSchedule select(int expected, UUID slotId, Instant now) {
        requireScheduling(expected);
        var chosen = effectiveSelection(now);
        if (slotId != null && slotId.equals(chosen)) return this;
        if (chosen != null || slots.stream().noneMatch(slot -> slot.id().equals(slotId) && slot.upcoming(now))) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return new InterviewSchedule(state, version, venue, slots, slotId, now, null, firstConfirmedAt);
    }

    /** 원장이 다시 확인한 후보가 강사의 선택과 일치하고 아직 시작하지 않았을 때만 확정한다. */
    InterviewSchedule confirm(int expected, UUID slotId, Instant now) {
        if (expected != version || slotId == null || !slotId.equals(selectedSlotId) || instructorConfirmedAt == null) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        if ("CONFIRMED".equals(state)) return this;
        requireScheduling(expected);
        if (effectiveSelection(now) == null) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        return new InterviewSchedule("CONFIRMED", version, venue, slots, slotId, instructorConfirmedAt,
                now, firstConfirmedAt == null ? now : firstConfirmedAt);
    }

    /** 제시된 후보 중 선택할 시간이 없는 강사가 원장에게 새 회차를 요청한다. */
    InterviewSchedule requestOthers(int expected, Instant now) {
        requireScheduling(expected);
        if (needsProposal(now) || effectiveSelection(now) != null) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return nextRound();
    }

    /** 해당 일정이 시작하기 전까지만 별도 장소를 수정한다. 빈 값은 학원 주소를 뜻한다. */
    InterviewSchedule relocate(int expected, UUID slot, String place, Instant now) {
        if (version != expected || !selectedSlotId.equals(slot) || !canCancel(now)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        var next = place == null || place.isBlank() ? null : place.strip();
        if (Objects.equals(venue, next)) return this;
        return new InterviewSchedule(state, version, next, slots, selectedSlotId,
                instructorConfirmedAt, ownerConfirmedAt, firstConfirmedAt);
    }

    /** 이미 시작한 확정 면접은 학원 제외로도 단순 취소하지 않는다. */
    public boolean canCancel(Instant now) {
        if ("SCHEDULING".equals(state)) return true;
        return "CONFIRMED".equals(state)
                && slots.stream().anyMatch(slot -> slot.id().equals(selectedSlotId) && slot.upcoming(now));
    }

    /** 재조율로 기존 약속을 즉시 해제한다. 선택 전에는 다른 후보 요청 절차를 이용한다. */
    InterviewSchedule reschedule(Seen seen, Instant now) {
        requireChangeable(seen, now);
        if (effectiveSelection(now) == null) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        return nextRound();
    }

    /** 취소 시 확정됐던 후보와 시각은 과거 이력으로 보존한다. */
    InterviewSchedule cancel(Seen seen, Instant now) {
        requireChangeable(seen, now);
        return new InterviewSchedule("CANCELLED", version, venue, slots, selectedSlotId,
                instructorConfirmedAt, ownerConfirmedAt, firstConfirmedAt);
    }

    /** 조회 뒤 강사 선택이 만료되거나 확정됐으면 최신 화면을 다시 보도록 한다. */
    private void requireChangeable(Seen seen, Instant now) {
        if (!canCancel(now) || !new Seen(version, state, effectiveSelection(now)).equals(seen)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 예정 종료 시각부터 현재 확정한 후보에 대해서만 실제 진행 결과를 받는다. */
    InterviewSchedule recordAttendance(Attendance attendance, Instant now) {
        if (!"CONFIRMED".equals(state) || heldStatus != null || !hasConfirmedSlot()
                || version != attendance.scheduleVersion() || !attendance.slotId().equals(selectedSlotId)
                || slots.stream().noneMatch(s -> s.id().equals(selectedSlotId) && !now.isBefore(s.time().endAt()))) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        if (attendance.rescheduling()) return nextRound();
        return new InterviewSchedule("CLOSED", version, venue, slots, selectedSlotId,
                instructorConfirmedAt, ownerConfirmedAt, firstConfirmedAt, attendance.status());
    }

    /** 면접 종료 뒤에는 실제 진행 기록이 있어야 상대 정보를 볼 수 있다. */
    public boolean held() {
        return "CLOSED".equals(state) && heldStatus == Attendance.Status.HELD;
    }

    /** 이전 후보는 저장소에 보존하고 새 회차에 대한 응답만 초기화한다. */
    private InterviewSchedule nextRound() {
        return new InterviewSchedule("SCHEDULING", version + 1, null, List.of(), null, null, null, firstConfirmedAt);
    }

    /** 이미 끝나거나 교체된 회차의 요청으로 현재 일정을 바꿀 수 없다. */
    private void requireScheduling(int expected) {
        if (!"SCHEDULING".equals(state) || version != expected) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 아직 후보를 제시하지 않은 회차와 모두 만료된 회차를 구분한다. */
    public boolean expired(Instant now) {
        return "SCHEDULING".equals(state) && !slots.isEmpty() && !slots.getLast().upcoming(now);
    }

    /** 원장이 새 후보를 등록할 수 있는지 판단한다. */
    public boolean needsProposal(Instant now) {
        return "SCHEDULING".equals(state) && (slots.isEmpty() || expired(now));
    }

    /** 같은 제출은 기존 후보 ID를 돌려준다. 모두 만료된 뒤 새로 제시할 때만 회차를 올린다. */
    InterviewSchedule propose(int expectedVersion, List<Time> times, String place, Instant now) {
        requireScheduling(expectedVersion);
        if (times == null || times.size() != SLOT_COUNT || times.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        var ordered = times.stream().sorted(Comparator.comparing(Time::startAt)).toList();
        var override = place == null || place.isBlank() ? null : place.strip();
        if (Objects.equals(override, venue) && ordered.equals(slots.stream().map(Slot::time).toList())) {
            return this;
        }
        Instant previousEnd = null;
        for (var time : ordered) {
            if (!time.startAt().isAfter(now) || (previousEnd != null && time.startAt().isBefore(previousEnd))) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
            previousEnd = time.endAt();
        }
        if (!needsProposal(now)) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        var next = ordered.stream().map(time -> new Slot(UUID.randomUUID(), time)).toList();
        return new InterviewSchedule(state, slots.isEmpty() ? version : version + 1, override, next,
                null, null, null, firstConfirmedAt);
    }

    /** 장소와 일정이 로그에 출력되지 않게 한다. */
    @Override
    public String toString() {
        return "InterviewSchedule[가림]";
    }
}
