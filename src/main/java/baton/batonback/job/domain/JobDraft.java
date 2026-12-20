package baton.batonback.job.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Predicate;

/** 한 공고의 본문과 과목·수강 대상·시간표를 함께 변경하는 초안이다. */
public record JobDraft(UUID id, UUID academyId, Integer publicNo, JobDetails details,
        int conditionVersion, Instant conditionChangedAt, long rowVersion, Instant updatedAt) {

    /** 공고 번호는 저장 시 DB가 발급한다. 학원 인증과 모집 전 필수 조건은 검사하지 않는다. */
    public static JobDraft create(UUID academyId, JobDetails details, Instant now,
            Predicate<String> containsName, Predicate<String> validRegion) {
        details.validate(containsName, validRegion);
        return new JobDraft(UUID.randomUUID(), academyId, null, details, 1, null, 0, now);
    }

    /** 편집 또는 삭제 요청이 화면에서 마지막으로 확인한 초안에 대한 것인지 확인한다. */
    public void expect(long version) {
        if (rowVersion != version) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 제목, 모집 인원, 마감, 표시 설정, 안내만 수정하면 추천 조건 버전은 유지한다. */
    public JobDraft replace(long version, JobDetails next, Instant now,
            Predicate<String> containsName, Predicate<String> validRegion) {
        expect(version);
        next.validate(containsName, validRegion);
        boolean changed = !details.conditions().equals(next.conditions());
        return new JobDraft(id, academyId, publicNo, next, changed ? conditionVersion + 1 : conditionVersion,
                changed ? now : conditionChangedAt, rowVersion, now);
    }
}
