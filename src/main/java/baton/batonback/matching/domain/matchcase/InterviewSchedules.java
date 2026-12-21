package baton.batonback.matching.domain.matchcase;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 매칭 잠금 안에서만 현재 면접과 후보를 변경한다. */
public interface InterviewSchedules {

    /** 이전 일정 회차의 후보는 제외한다. */
    Optional<InterviewSchedule> current(UUID caseId);

    /** 원장이 제시한 장소, 후보 세 개와 진행 이력을 저장한다. */
    void save(MatchCase match, InterviewSchedule schedule, Instant now);

    /** 아직 처리하지 않은 일정 회차에서만 만료 이력을 기록한다. */
    boolean recordExpiry(UUID caseId, int version, Instant now);
}
