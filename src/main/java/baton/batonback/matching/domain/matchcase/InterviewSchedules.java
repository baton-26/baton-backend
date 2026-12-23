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

    /** 현재 일정과 이력을 함께 반영하고 알림 중복 방지에 쓸 사건 ID를 돌려준다. */
    UUID update(UUID caseId, InterviewSchedule schedule, UUID actor, InterviewSchedule.Event event, Instant now);

    /** 회차를 바꾼 직후 같은 사람이 보낸 재전송인지 확인한다. */
    boolean recorded(UUID caseId, int version, UUID actor, InterviewSchedule.Event event);

    /** 아직 처리하지 않은 일정 회차에서만 만료 이력을 기록한다. */
    boolean recordExpiry(UUID caseId, int version, Instant now);

    /** 이전 요청의 기록자·회차·후속 선택이 모두 같은지 검사한다. */
    boolean alreadyRecorded(UUID id, UUID actor, Attendance attendance);

    /** 진행 여부, 필요한 경우 매칭 종료와 비공개 이력을 함께 저장한다. */
    UUID record(UUID id, UUID actor, Attendance attendance, InterviewSchedule next, Instant now);

    /** 여러 매칭을 잠근 뒤 각 면접의 현재 일정을 변경용으로 읽는다. */
    Optional<InterviewSchedule> lock(UUID caseId);
}
