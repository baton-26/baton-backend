package baton.batonback.matching.domain.policy;

import java.time.LocalDate;
import java.util.Objects;

/** 공고의 근무 기간 또는 강사의 근무 가능 기간이다. 종료일은 근무 가능한 마지막 날이다. */
public record WorkPeriod(Type type, LocalDate start, boolean startNegotiable, LocalDate end) {

    /** 기간 자체를 협의하는 경우 장기와 단기 모두 대상으로 삼는다. */
    public enum Type {
        LONG, SHORT, NEGOTIABLE
    }

    /** 시작일을 비울 수 있는 경우와 기간의 선후 관계를 확인한다. */
    public WorkPeriod {
        Objects.requireNonNull(type);
        if (start == null && !startNegotiable) {
            throw new IllegalArgumentException("시작일 또는 시작일 협의가 필요합니다.");
        }
        if (end != null && (type != Type.SHORT || (start != null && end.isBefore(start)))) {
            throw new IllegalArgumentException("단기 근무 종료일을 확인해 주세요.");
        }
    }

    /** 한쪽이 장단기를 정하지 않았다면 기간 종류로는 어긋나지 않는다. */
    boolean acceptsType(WorkPeriod other) {
        return type == other.type || type == Type.NEGOTIABLE || other.type == Type.NEGOTIABLE;
    }

    /** 시작일 입력이 선택인 경우에도 제시한 날짜가 상대방의 종료일 뒤인지 확인한다. */
    boolean endsBeforeStartOf(WorkPeriod other) {
        return end != null && other.start != null && end.isBefore(other.start);
    }

    /** 공고의 예정일보다 강사가 늦게 시작할 때만 시작일 조율이 필요하다. */
    boolean startsAfter(WorkPeriod requested) {
        return start != null && requested.start != null && start.isAfter(requested.start);
    }

    /** 종료일을 양쪽 모두 제시한 경우 강사가 마지막 날까지 근무할 수 있어야 한다. */
    boolean endsBefore(WorkPeriod requested) {
        return end != null && requested.end != null && end.isBefore(requested.end);
    }
}
