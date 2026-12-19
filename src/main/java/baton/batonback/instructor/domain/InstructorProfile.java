package baton.batonback.instructor.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/** 본인 작성 프로필과 구직 상태를 함께 관리한다. */
public record InstructorProfile(UUID accountId, Preferences preferences, String intro, String scheduleNote,
        Status status, int conditionVersion, Instant conditionChangedAt, Instant completedAt, Instant updatedAt) {

    /** 중지해도 진행 중인 추천을 종료하지 않는다. */
    public enum Status { SEARCHING, PAUSED }

    /** 아직 한 번도 저장하지 않은 화면의 버전은 0이다. */
    public static InstructorProfile draft(UUID accountId) {
        return new InstructorProfile(accountId, Preferences.blank(), null, null, Status.PAUSED, 0, null, null, null);
    }

    /** 버전이 같아도 사용자가 마지막으로 확인한 수정 시각이 다르면 덮어쓰지 않는다. */
    public void expect(int version, Instant seenAt) {
        if (conditionVersion != version || !java.util.Objects.equals(updatedAt, seenAt)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
    }

    /** 소개와 메모만 바뀐 경우 기존 조건과 변경 시각을 유지한다. */
    public InstructorProfile edit(Preferences next, String description, String note, Instant now) {
        next.validate();
        ProfileChecks.anonymous("intro", description, 1000);
        ProfileChecks.anonymous("scheduleNote", note, 500);
        boolean ready = next.complete(day(now));
        ProfileChecks.require(status != Status.SEARCHING || ready, "preferences");
        boolean changed = !preferences.equals(next);
        int version = Math.max(1, conditionVersion + (changed ? 1 : 0));
        Instant finished = ready ? (completedAt == null ? now : completedAt) : null;
        return new InstructorProfile(accountId, next, description, note, status, version,
                changed ? now : conditionChangedAt, finished, now);
    }

    /** 현재 상태를 다시 요청하면 기존 결과를 유지한다. 시작 시점에 기간도 재검사한다. */
    public InstructorProfile search(Status requested, Instant now) {
        if (requested == Status.SEARCHING) {
            ProfileChecks.require(preferences.complete(day(now)), "preferences");
        }
        if (status == requested) {
            return this;
        }
        return new InstructorProfile(accountId, preferences, intro, scheduleNote, requested, conditionVersion,
                conditionChangedAt, completedAt, now);
    }

    /** 단기 구직 가능일은 서울 날짜로 판정한다. */
    private LocalDate day(Instant now) {
        return LocalDate.ofInstant(now, ZoneId.of("Asia/Seoul"));
    }

    /** 사용자 작성 본문은 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "InstructorProfile[가림]";
    }
}
