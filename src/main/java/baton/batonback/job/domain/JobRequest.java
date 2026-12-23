package baton.batonback.job.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Predicate;

/** 학원 하나에 속하는 구인 공고다. 모집을 시작한 뒤에는 초안 편집 경로를 사용할 수 없다. */
public record JobRequest(UUID id, UUID academyId, Integer publicNo, JobStatus status, JobDetails details,
        int conditionVersion, Instant conditionChangedAt, long rowVersion, Instant updatedAt) {

    /** 공고 번호는 저장 시 DB가 발급한다. 학원 인증과 모집 전 필수 조건은 검사하지 않는다. */
    public static JobRequest create(UUID academyId, JobDetails details, Instant now,
            Predicate<String> containsName, Predicate<String> validRegion) {
        details.validate(containsName, validRegion);
        return new JobRequest(UUID.randomUUID(), academyId, null, JobStatus.DRAFT, details, 1, null, 0, now);
    }

    /** 다른 작업이 먼저 반영됐으면 사용자가 최신 공고를 다시 확인해야 한다. */
    private void expect(long version) {
        if (rowVersion != version) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 초안 전용 수정과 삭제로 모집 상태를 우회할 수 없게 한다. */
    public void requireDraft(long version) {
        expect(version);
        require(status == JobStatus.DRAFT);
    }

    /** 제목, 모집 인원, 마감, 표시 설정, 안내만 수정하면 추천 조건 버전은 유지한다. */
    public JobRequest replace(long version, JobDetails next, Instant now,
            Predicate<String> containsName, Predicate<String> validRegion) {
        requireDraft(version);
        next.validate(containsName, validRegion);
        boolean changed = !details.conditions().equals(next.conditions());
        return new JobRequest(id, academyId, publicNo, status, next, changed ? conditionVersion + 1 : conditionVersion,
                changed ? now : conditionChangedAt, rowVersion, now);
    }

    /** 같은 상태에 대한 반복 요청은 기존 객체를 돌려주고, 새 이력이나 버전은 만들지 않는다. */
    public JobRequest change(JobEvent.Type event, long version, Instant now, boolean approved,
            Predicate<String> containsName, Predicate<String> validRegion) {
        expect(version);
        return switch (event) {
            case AUTO_PAUSED -> throw new IllegalArgumentException("자동 중지는 마감 작업에서만 처리합니다.");
            case OPENED, RESUMED -> {
                if (status == JobStatus.OPEN) yield this;
                require(status == (event == JobEvent.Type.OPENED ? JobStatus.DRAFT : JobStatus.PAUSED));
                if (!approved) {
                    throw new BusinessException(JobErrorCode.JOB_ACADEMY_NOT_APPROVED);
                }
                details.requireReady(now, containsName, validRegion);
                yield withState(JobStatus.OPEN, details, now);
            }
            case PAUSED -> {
                require(status == JobStatus.OPEN || status == JobStatus.PAUSED);
                yield withState(JobStatus.PAUSED, details, now);
            }
            case CLOSED -> {
                require(status != JobStatus.DRAFT);
                yield withState(JobStatus.CLOSED, details, now);
            }
            case BOARD_ON, BOARD_OFF -> {
                require(status == JobStatus.OPEN || status == JobStatus.PAUSED);
                yield withState(status, details.withVisibility(event == JobEvent.Type.BOARD_ON), now);
            }
        };
    }

    /** 계정 제한은 공고의 조건이나 게시 설정을 변경하지 않는다. */
    public JobRequest restrict(boolean close, Instant now) {
        if (status != JobStatus.OPEN && status != JobStatus.PAUSED) return this;
        return withState(close ? JobStatus.CLOSED : JobStatus.PAUSED, details, now);
    }

    /** 마감 연장과 재개는 별개의 결정이다. 연장만으로 중지한 모집을 다시 열지 않는다. */
    public JobRequest extendDeadline(long version, Instant requested, Instant now) {
        expect(version);
        require(status == JobStatus.OPEN || status == JobStatus.PAUSED);
        return withState(status, details.extendDeadline(requested, now), now);
    }

    /** 모집 상태·게시판 설정·마감만 바꿔도 강사와 대조할 조건 버전은 바뀌지 않는다. */
    private JobRequest withState(JobStatus next, JobDetails form, Instant now) {
        if (status == next && details.equals(form)) {
            return this;
        }
        return new JobRequest(id, academyId, publicNo, next, form, conditionVersion, conditionChangedAt, rowVersion, now);
    }

    /** 현재 상태에서 불가능한 요청은 공통 충돌 응답으로 알린다. */
    private static void require(boolean allowed) {
        if (!allowed) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 게시 설정과 마감은 전용 절차에서만 바꾼다. 안내만 고쳤다면 추천 조건은 그대로 둔다. */
    public JobRequest revise(long version, JobDetails next, Instant now,
            Predicate<String> containsName, Predicate<String> validRegion) {
        expect(version);
        require(status == JobStatus.OPEN || status == JobStatus.PAUSED);
        require(details.closesAt().equals(next.closesAt()) && details.boardVisible().equals(next.boardVisible()));
        next.requireComplete(containsName, validRegion);
        if (details.conditions().equals(next.conditions())) return withState(status, next, now);
        return new JobRequest(id, academyId, publicNo, status, next, conditionVersion + 1, now, version, now);
    }
}
