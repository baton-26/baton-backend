package baton.batonback.job.application.query;

import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobRequest;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.shared.Slice;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 원장이 소유한 학원으로만 범위를 제한하는 공고 조회다. */
public interface JobViews {

    /** 목록은 본문과 시간표를 가져오지 않는다. */
    Slice<Summary> list(List<UUID> academyIds, JobStatus status, UUID cursor, int size);

    /** 원장의 공고 한 건을 읽는다. */
    Detail detail(List<UUID> academyIds, UUID id);

    /** 공고 목록에서 상태, 공개 설정과 마감을 확인하는 데 필요한 값이다. */
    record Summary(UUID id, UUID academyId, int publicNo, String title, JobStatus status, boolean boardVisible,
            Instant closesAt, long rowVersion, Instant updatedAt) {}

    /** 원장 본인 전용이며 공개 게시판과 추천에 이 형식을 사용하지 않는다. */
    record Detail(UUID id, UUID academyId, int publicNo, JobStatus status, JobDetails details, int conditionVersion,
            long rowVersion, Instant updatedAt, List<String> missingFields) {

        /** 저장 직후에는 이미 읽은 값으로 응답한다. */
        public static Detail saved(JobRequest job) {
            return new Detail(job.id(), job.academyId(), job.publicNo(), job.status(), job.details(),
                    job.conditionVersion(), job.rowVersion(), job.updatedAt(), job.details().missingFields());
        }
    }
}
