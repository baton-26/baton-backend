package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 매칭에 속한 면접의 현재 일정이다. 장소가 비어 있으면 해당 학원의 주소를 사용한다. */
public record InterviewSchedule(String state, int version, String venue, List<Slot> slots) {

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
        if (!"SCHEDULING".equals(state) || expectedVersion != version) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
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
        return new InterviewSchedule(state, slots.isEmpty() ? version : version + 1, override, next);
    }

    /** 장소와 일정이 로그에 출력되지 않게 한다. */
    @Override
    public String toString() {
        return "InterviewSchedule[가림]";
    }
}
