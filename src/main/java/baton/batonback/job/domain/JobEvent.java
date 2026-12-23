package baton.batonback.job.domain;

import java.time.Instant;
import java.util.UUID;

/** 공고가 실제로 바뀐 순간의 처리자와 조건 버전을 남기는 변경 불가 이력이다. */
public record JobEvent(UUID id, UUID jobRequestId, UUID actorId, Type type, int conditionVersion, Instant occurredAt) {

    /** 클라이언트가 임의의 사건을 입력하지 못하도록 서버가 요청 경로와 변경 내용으로 결정한다. */
    public enum Type {
        OPENED, PAUSED, RESUMED, CLOSED, BOARD_ON, BOARD_OFF, AUTO_PAUSED
    }

    /** 저장한 공고에서 시각과 버전을 가져와 이력과 일치시킨다. */
    public static JobEvent recorded(JobRequest saved, UUID actorId, Type type) {
        return new JobEvent(UUID.randomUUID(), saved.id(), actorId, type, saved.conditionVersion(), saved.updatedAt());
    }
}
