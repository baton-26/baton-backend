package baton.batonback.job.web;

import baton.batonback.job.domain.JobConditions;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobSlot;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.FieldViolation;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** HTTP 역직렬화가 끝난 뒤에 도메인 값을 만들어 입력란별 오류가 일반 형식 오류로 바뀌지 않게 한다. */
record JobDraftForm(String title, BigDecimal headcount, Instant closesAt, Boolean boardVisible,
        String dutyNote, String extraNote, Conditions conditions) {

    /** 미입력 조건은 빈 조건으로 처리한다. */
    JobDetails toDetails() {
        return new JobDetails(title, exact(headcount, "details.headcount", BigDecimal::intValueExact),
                closesAt, boardVisible, dutyNote, extraNote,
                conditions == null ? JobConditions.empty() : conditions.toConditions());
    }

    /** 수정으로 변경할 수 있는 구인 조건만 받는다. */
    record Conditions(List<String> subjects, String otherSubjectName, List<String> grades,
            String workType, String workRegionId, List<Slot> slots, String termType, LocalDate startOn,
            Boolean startNegotiable, LocalDate endOn, String payUnit, BigDecimal payMin, BigDecimal payMax,
            BigDecimal minCareerMonths, List<String> extraDuties, Map<String, String> adjustments) {

        /** 과목·수강 대상과 시간표의 형식 및 중복을 도메인 규칙에 따라 확인한다. */
        JobConditions toConditions() {
            var times = slots == null ? List.<JobSlot>of()
                    : slots.stream().map(slot -> slot == null ? null : slot.toSlot()).toList();
            return new JobConditions(subjects, otherSubjectName, grades, workType, workRegionId, times,
                    termType, startOn, startNegotiable, endOn, payUnit,
                    exact(payMin, "details.conditions.payMin", BigDecimal::longValueExact),
                    exact(payMax, "details.conditions.payMax", BigDecimal::longValueExact),
                    exact(minCareerMonths, "details.conditions.minCareerMonths", BigDecimal::intValueExact),
                    extraDuties, adjustments);
        }

        /** 직접 입력한 과목명이 로그에 기록되지 않게 한다. */
        @Override
        public String toString() {
            return "Conditions[가림]";
        }
    }

    /** 자정과 입력 누락을 구별하며 요일·시각의 소수점은 잘라내지 않는다. */
    record Slot(BigDecimal weekday, BigDecimal startMin, BigDecimal endMin) {

        /** 유효한 정수만 분 단위 근무 구간으로 바꾼다. */
        JobSlot toSlot() {
            return new JobSlot(exact(weekday, "details.conditions.slots", BigDecimal::intValueExact),
                    exact(startMin, "details.conditions.slots", BigDecimal::intValueExact),
                    exact(endMin, "details.conditions.slots", BigDecimal::intValueExact));
        }
    }

    /** 버전을 반올림하거나 잘라서 다른 버전으로 처리하지 않는다. */
    static long version(BigDecimal number) {
        return exact(number, "rowVersion", BigDecimal::longValueExact);
    }

    /** JSON 숫자를 정수로 바로 받으면 소수부가 사라지므로 손실 없는 변환만 허용한다. */
    private static <T> T exact(BigDecimal number, String field, Function<BigDecimal, T> convert) {
        if (number == null) {
            return null;
        }
        try {
            return convert.apply(number);
        } catch (ArithmeticException ex) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID,
                    List.of(new FieldViolation(field, "TYPE_MISMATCH", "허용 범위의 정수를 입력해 주세요.")));
        }
    }

    /** 자유 입력 양식을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "JobDraftForm[가림]";
    }
}
