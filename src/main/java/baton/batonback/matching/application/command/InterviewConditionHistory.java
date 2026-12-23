package baton.batonback.matching.application.command;

import baton.batonback.matching.application.query.ConditionNotice;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import java.time.Instant;
import java.util.UUID;

/** 면접 유지·취소 결정과 상대에게 보이는 익명 변경 이력을 함께 남긴다. */
public interface InterviewConditionHistory {

    /** 알림이 참조할 실제 진행 이력의 ID를 돌려준다. */
    UUID record(UUID id, UUID round, UUID actor, InterviewSchedule schedule, ConditionNotice notice, Instant now);
}
