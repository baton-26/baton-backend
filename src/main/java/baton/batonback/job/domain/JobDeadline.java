package baton.batonback.job.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 마감 처리에 필요한 모집 중 공고의 정보다. 시간표와 과목 등 변경하지 않을 조건은 읽지 않는다. */
public record JobDeadline(UUID id, UUID academyId, Instant closesAt, int conditionVersion, long rowVersion) {

    /** 마감 시각부터 중지 대상이다. 자동 처리이므로 이력에 원장의 ID를 넣지 않는다. */
    public Optional<JobEvent> autoPause(Instant now) {
        if (closesAt == null || closesAt.isAfter(now)) {
            return Optional.empty();
        }
        return Optional.of(new JobEvent(UUID.randomUUID(), id, null, JobEvent.Type.AUTO_PAUSED,
                conditionVersion, now));
    }
}
