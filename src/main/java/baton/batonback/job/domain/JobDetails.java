package baton.batonback.job.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.FieldViolation;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** 원장이 저장하는 전체 양식이다. 공고 번호, 학원, 상태와 버전은 양식으로 바꿀 수 없다. */
public record JobDetails(String title, Integer headcount, Instant closesAt, Boolean boardVisible,
        String dutyNote, String extraNote, JobConditions conditions) {

    /** 공백과 기본값을 통일하고 마감 시각은 PostgreSQL 정밀도에 맞춘다. */
    public JobDetails {
        title = JobChecks.text(title);
        dutyNote = JobChecks.text(dutyNote);
        extraNote = JobChecks.text(extraNote);
        closesAt = closesAt == null ? null : closesAt.truncatedTo(ChronoUnit.MICROS);
        boardVisible = Boolean.TRUE.equals(boardVisible);
        conditions = conditions == null ? JobConditions.empty() : conditions;
    }

    /** 학원만 선택하고 다른 항목은 다음에 작성할 수 있다. */
    public static JobDetails empty() {
        return new JobDetails(null, null, null, false, null, null, null);
    }

    /** 미정인 항목은 허용하되 이미 입력한 값과 공개될 문구는 검사한다. */
    void validate(Predicate<String> containsName, Predicate<String> validRegion) {
        JobChecks.anonymous("details.title", title, 60, containsName);
        JobChecks.anonymous("details.dutyNote", dutyNote, 1000, containsName);
        JobChecks.anonymous("details.extraNote", extraNote, 500, containsName);
        JobChecks.require(headcount == null || headcount > 0, "details.headcount");
        conditions.validate(containsName);
        checkWorkDates(closesAt, "details.closesAt");
        String region = conditions.workRegionId();
        JobChecks.require(region == null || region.matches("[0-9]{10}") && validRegion.test(region),
                "details.conditions.workRegionId");
    }

    /** 이어 쓰기 화면에서 빠진 항목을 찾을 수 있게 입력 경로를 반환한다. */
    public List<String> missingFields() {
        var missing = new ArrayList<String>();
        if (title == null) missing.add("details.title");
        if (headcount == null) missing.add("details.headcount");
        if (closesAt == null) missing.add("details.closesAt");
        if (dutyNote == null) missing.add("details.dutyNote");
        conditions.collectMissing(missing);
        return List.copyOf(missing);
    }

    /** 임시 저장 뒤 학원명이나 지역 정보가 바뀔 수 있어 시작과 재개 때 현재 기준으로 검사한다. */
    void requireReady(Instant now, Predicate<String> containsName, Predicate<String> validRegion) {
        requireComplete(containsName, validRegion);
        if (!closesAt.isAfter(now)) {
            throw new BusinessException(JobErrorCode.JOB_CLOSES_AT_PASSED, List.of(
                    new FieldViolation("details.closesAt", "PAST", "현재보다 늦은 마감 시각을 선택해 주세요.")));
        }
    }

    /** 모집을 다시 시작하지 않는 조건 수정에서는 기존 마감을 유지한다. */
    void requireComplete(Predicate<String> containsName, Predicate<String> validRegion) {
        var missing = missingFields();
        if (!missing.isEmpty()) {
            throw new BusinessException(JobErrorCode.JOB_REQUIRED_FIELDS_MISSING, missing.stream()
                    .map(field -> new FieldViolation(field, "REQUIRED", "모집에 필요한 항목입니다.")).toList());
        }
        validate(containsName, validRegion);
    }

    /** DB에 저장되는 정밀도로 비교해 같은 시각을 연장으로 처리하지 않는다. */
    JobDetails extendDeadline(Instant requested, Instant now) {
        Instant next = requested.truncatedTo(ChronoUnit.MICROS);
        JobChecks.require(next.isAfter(now) && closesAt != null && next.isAfter(closesAt), "closesAt");
        checkWorkDates(next, "closesAt");
        return new JobDetails(title, headcount, next, boardVisible, dutyNote, extraNote, conditions);
    }

    /** 고정 시작일과 단기 근무 종료일을 넘긴 마감은 허용하지 않는다. */
    private void checkWorkDates(Instant value, String field) {
        if (value == null) {
            return;
        }
        var day = value.atZone(ZoneId.of("Asia/Seoul")).toLocalDate();
        if (!conditions.startNegotiable() && conditions.startOn() != null) {
            JobChecks.require(!day.isAfter(conditions.startOn()), field);
        }
        JobChecks.require(conditions.endOn() == null || !day.isAfter(conditions.endOn()), field);
    }

    /** 게시판 공개 여부만 바꾸고 추천 조건과 마감은 보존한다. */
    JobDetails withVisibility(boolean visible) {
        return new JobDetails(title, headcount, closesAt, visible, dutyNote, extraNote, conditions);
    }

    /** 입력 내용을 진단 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "JobDetails[가림]";
    }
}
