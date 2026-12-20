package baton.batonback.job.application.query;

import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobDraft;
import baton.batonback.shared.Slice;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 원장이 소유한 학원으로만 범위를 제한하는 초안 조회다. */
public interface JobDraftViews {

    /** 목록은 본문과 시간표를 가져오지 않는다. */
    Slice<Summary> list(List<UUID> academyIds, UUID cursor, int size);

    /** 원장이 이어서 작성할 초안 한 건을 읽는다. */
    Detail detail(List<UUID> academyIds, UUID id);

    /** 초안 목록에서 선택하고 삭제할 때 필요한 값이다. */
    record Summary(UUID id, UUID academyId, int publicNo, String title, String status, long rowVersion,
            Instant updatedAt) {}

    /** 원장 본인 전용이며 공개 게시판과 추천에 이 형식을 사용하지 않는다. */
    record Detail(UUID id, UUID academyId, int publicNo, String status, JobDetails details, int conditionVersion,
            long rowVersion, Instant updatedAt, List<String> missingFields) {

        /** 저장 직후에는 이미 읽은 값으로 응답한다. */
        public static Detail saved(JobDraft draft) {
            return new Detail(draft.id(), draft.academyId(), draft.publicNo(), "DRAFT", draft.details(),
                    draft.conditionVersion(), draft.rowVersion(), draft.updatedAt(), draft.details().missingFields());
        }
    }
}
