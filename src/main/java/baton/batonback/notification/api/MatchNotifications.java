package baton.batonback.notification.api;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 매칭 상태를 바꾸는 트랜잭션 안에서 양측의 추천 알림을 기록한다. */
public interface MatchNotifications {

    /** 이메일 발송 대기 시각이 없으면 서비스 안에서만 표시한다. */
    void recommended(UUID match, UUID round, UUID owner, UUID instructor, Instant now, Instant emailAt);

    /** 안내가 저장된 회차를 묶어서 확인한다. */
    Set<UUID> reminded(List<UUID> rounds);

    /** 응답 기한 안내를 한 사람에게 한 번만 저장한다. */
    boolean remind(UUID match, UUID round, UUID recipient, Instant now, Instant emailAt);

    /** 본인이 이미 응답한 회차의 미발송 안내만 취소한다. */
    void answered(UUID match, UUID round, UUID recipient, Instant now);

    /** 종료·대체된 회차에 한해 양쪽의 발송 대기를 취소한다. */
    void stopRequests(UUID match, UUID round, Instant now);

    /** 양쪽이 함께 결정한 면접 조율 시작을 알린다. */
    void matched(UUID match, UUID round, UUID owner, UUID instructor, Instant now);

    /** 강사에게 장소를 공개하지 않고 이번 일정의 시간 선택을 요청한다. */
    void selectSlot(UUID match, int version, UUID instructor, Instant now);

    /** 현재 후보가 모두 만료되면 원장에게 재제시를 요청한다. */
    void requestNewSlots(UUID match, int version, UUID owner, Instant now);

    /** 시간과 장소를 본문에 넣지 않는 면접 관련 알림 종류다. */
    enum InterviewNotice { CONDITION_CHANGE_NOTICE, INTERVIEW_CONDITION_CANCELLED, SLOT_SELECTED, OTHER_SLOTS_REQUESTED, INTERVIEW_CONFIRMED,
        INTERVIEW_RESCHEDULED, INTERVIEW_CANCELLED, INTERVIEW_PLACE_CHANGED, DISCLOSURE_READY, INTERVIEW_NOT_HELD,
        HIRING_CONFIRM_REQUEST, NOT_HIRED, RESULT_RECORD_REQUEST,
        HIRING_REVIEW_REQUIRED, HIRING_REVIEW_RESOLVED, HIRING_DISPUTED, HIRING_DISPUTE_RESOLVED, HIRING_CONFIRMED }

    /** 진행 이력 한 건을 기준으로 필요한 당사자에게만 알린다. */
    void interview(UUID match, UUID event, UUID recipient, InterviewNotice kind, Instant now);

    /** 학원 제외로 면접이 취소된 사실만 상대에게 알린다. */
    void cancelled(UUID match, UUID recipient, UUID round, Instant now);

    /** 종료 알림은 학원 제외 등 내부 사유를 담지 않는다. */
    void ended(UUID match, UUID recipient, UUID round, Instant now);

    /** 재확인은 변경 상대에게만 발송한다. */
    void reconfirm(UUID match, UUID round, UUID recipient, Instant now, Instant emailAt);

    /** 조건 변경으로 끝난 추천을 양쪽에 안내한다. */
    void conditionEnded(UUID match, UUID round, UUID recipient, Instant now);
}
