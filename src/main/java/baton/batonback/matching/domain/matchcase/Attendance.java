package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;

/** 한 확정 일정에 대한 실제 진행 기록이다. 미진행일 때만 사유와 후속 선택을 받는다. */
public record Attendance(int scheduleVersion, UUID slotId, Status status, Reason reason, Next next) {

    /** 대면과 전화·화상 면접을 동일하게 판단한다. */
    public enum Status { HELD, NOT_HELD }

    /** 운영자와 기록자 외에는 미진행의 상세 사유를 노출하지 않는다. */
    public enum Reason { CANCELLED, NO_SHOW, OTHER }

    /** 새 회차를 열거나 해당 매칭을 끝낸다. */
    public enum Next { RESCHEDULE, CLOSE }

    /** 진행 여부와 관련 없는 사유나 선택이 섞인 요청은 거절한다. */
    public Attendance {
        if (scheduleVersion < 1 || slotId == null || status == null
                || (status == Status.NOT_HELD) != (reason != null)
                || (status == Status.NOT_HELD) != (next != null)) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
    }

    /** 이전 회차를 보존하고 새 일정을 요청하는 경우다. */
    public boolean rescheduling() {
        return next == Next.RESCHEDULE;
    }
}
