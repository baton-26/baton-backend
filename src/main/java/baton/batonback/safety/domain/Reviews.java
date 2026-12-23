package baton.batonback.safety.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 신고 처리 상태와 조치 이력을 보관한다. */
public interface Reviews {

    /** 변경 전에는 해당 신고 행도 잠근다. */
    Review get(UUID id, boolean lock);

    /** 공개 답변은 신고자 본인의 접수 번호로만 찾는다. */
    Review own(UUID member, String number);

    /** 목록에는 신고 사유와 익명 사본을 포함하지 않는다. */
    record Summary(UUID id, String number, AbuseReport.Category category, AbuseReport.Type type, String status,
            long version, Instant createdAt) {}

    /** 처리 상태와 마지막으로 읽은 신고 ID를 기준으로 읽는다. */
    List<Summary> list(Review.Status status, UUID cursor, int limit);

    /** 신고 행의 검토 정보만 바꾼다. */
    void update(Review review);

    /** 해당 신고로 내린 조치에 한해 제재 기록을 확인한다. */
    Optional<Sanction> sanction(UUID report);

    /** 최초 처분을 기록한다. */
    void impose(Sanction sanction);

    /** 조기 해제 이력을 남긴다. */
    void release(Sanction sanction);
}
