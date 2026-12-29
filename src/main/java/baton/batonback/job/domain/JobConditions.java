package baton.batonback.job.domain;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** 추천 결과에 영향을 주는 조건들이다. 값이 같으면 입력 순서가 달라도 같은 조건으로 본다. */
public record JobConditions(List<String> subjects, String otherSubjectName, List<String> grades,
        String workType, String workRegionId, List<JobSlot> slots, String termType, LocalDate startOn,
        Boolean startNegotiable, LocalDate endOn, String payUnit, Long payMin, Long payMax,
        Integer minCareerMonths, List<String> extraDuties, Map<String, String> adjustments) {

    private static final String PATH = "details.conditions.";
    private static final Set<String> SUBJECTS = Set.of("KOREAN", "ENGLISH", "MATH", "SCIENCE", "SOCIAL",
            "ESSAY", "MUSIC", "ART", "SPORTS", "OTHER");
    private static final Set<String> GRADES = Set.of("ELEM_LOW", "ELEM_HIGH", "M1", "M2", "M3", "H1", "H2", "H3", "ADULT");
    private static final Set<String> WORK_TYPES = Set.of("REGULAR", "PART_TIME", "SPECIAL", "SUBSTITUTE");
    private static final Set<String> TERMS = Set.of("LONG", "SHORT", "NEGOTIABLE");
    private static final Set<String> PAY_UNITS = Set.of("HOURLY", "MONTHLY", "PER_LESSON");
    private static final Set<String> DUTIES = Set.of("MATERIALS", "STUDENT_COUNSEL", "PARENT_COUNSEL",
            "STUDY_MANAGEMENT", "NONE");
    private static final List<String> ADJUSTMENTS = List.of("teaching", "schedule", "term", "pay", "career", "duties");

    /** 순서를 고정하고 외부에서 바꿀 수 없는 값으로 복사한다. */
    public JobConditions {
        subjects = codes(subjects, SUBJECTS, "subjects");
        grades = codes(grades, GRADES, "grades");
        extraDuties = codes(extraDuties, DUTIES, "extraDuties");
        otherSubjectName = JobChecks.text(otherSubjectName);
        startNegotiable = Boolean.TRUE.equals(startNegotiable);
        slots = orderedSlots(slots);
        JobChecks.require(adjustments == null || adjustments.values().stream().noneMatch(Objects::isNull),
                PATH + "adjustments");
        adjustments = adjustments == null ? Map.of() : Map.copyOf(adjustments);
    }

    /** 게시판 필터와 공고 작성에 같은 과목·수강 대상 코드를 사용한다. */
    public static void validateBoardCodes(String subject, String grade) {
        JobChecks.require(subject == null || SUBJECTS.contains(subject), "subject");
        JobChecks.require(grade == null || GRADES.contains(grade), "grade");
    }

    /** 학원만 고른 채 첫 저장을 허용한다. */
    public static JobConditions empty() {
        return new JobConditions(null, null, null, null, null, null, null, null,
                false, null, null, null, null, null, null, null);
    }

    /** 입력한 조건들끼리 모순되지 않는지 확인한다. */
    void validate(Predicate<String> containsName) {
        JobChecks.require(otherSubjectName == null || subjects.contains("OTHER")
                && otherSubjectName.codePoints().noneMatch(Character::isISOControl), PATH + "otherSubjectName");
        JobChecks.anonymous(PATH + "otherSubjectName", otherSubjectName, 20, containsName);
        JobChecks.require(workType == null || WORK_TYPES.contains(workType), PATH + "workType");
        JobChecks.require(termType == null || TERMS.contains(termType), PATH + "termType");
        JobChecks.require("SHORT".equals(termType) == (endOn != null)
                && (startOn == null || endOn == null || startOn.isBefore(endOn)), PATH + "endOn");
        JobChecks.require(payUnit == null || PAY_UNITS.contains(payUnit), PATH + "payUnit");
        JobChecks.require(payMin == null || payMin > 0, PATH + "payMin");
        JobChecks.require(payMax == null || payMax > 0 && (payMin == null || payMin <= payMax), PATH + "payMax");
        JobChecks.require(minCareerMonths == null || minCareerMonths >= 0, PATH + "minCareerMonths");
        JobChecks.require(!extraDuties.contains("NONE") || extraDuties.size() == 1, PATH + "extraDuties");
        JobChecks.require(ADJUSTMENTS.containsAll(adjustments.keySet()) && adjustments.values().stream()
                .allMatch(value -> "REQUIRED".equals(value) || "NEGOTIABLE".equals(value)), PATH + "adjustments");
    }

    /** 아직 작성하지 않은 항목을 안내한다. 모집 가능 여부는 모집을 시작할 때 별도로 판단한다. */
    void collectMissing(List<String> missing) {
        if (subjects.isEmpty()) missing.add(PATH + "subjects");
        if (subjects.contains("OTHER") && otherSubjectName == null) missing.add(PATH + "otherSubjectName");
        if (grades.isEmpty()) missing.add(PATH + "grades");
        if (workType == null) missing.add(PATH + "workType");
        if (workRegionId == null) missing.add(PATH + "workRegionId");
        if (slots.isEmpty()) missing.add(PATH + "slots");
        if (termType == null) missing.add(PATH + "termType");
        if (startOn == null && !startNegotiable) missing.add(PATH + "startOn");
        if (payUnit == null) missing.add(PATH + "payUnit");
        if (payMin == null) missing.add(PATH + "payMin");
        if (payMax == null) missing.add(PATH + "payMax");
        if (minCareerMonths == null) missing.add(PATH + "minCareerMonths");
        for (String key : ADJUSTMENTS) {
            if (!adjustments.containsKey(key)) missing.add(PATH + "adjustments." + key);
        }
    }

    /** 지원하지 않는 코드와 중복 선택은 임시 저장에서도 거절한다. */
    private static List<String> codes(List<String> values, Set<String> allowed, String field) {
        if (values == null) {
            return List.of();
        }
        JobChecks.require(values.size() <= allowed.size() && values.stream().noneMatch(Objects::isNull)
                && allowed.containsAll(values) && values.stream().distinct().count() == values.size(), PATH + field);
        return values.stream().sorted().toList();
    }

    /** 구간을 먼저 검증한 뒤 요일과 시작 분으로 정렬해 인접한 두 줄씩만 비교한다. */
    private static List<JobSlot> orderedSlots(List<JobSlot> slots) {
        if (slots == null) {
            return List.of();
        }
        JobChecks.require(slots.size() <= 100 && slots.stream().noneMatch(Objects::isNull), PATH + "slots");
        slots.forEach(JobSlot::validate);
        var ordered = slots.stream().sorted(Comparator.comparing(JobSlot::weekday)
                .thenComparing(JobSlot::startMin)).toList();
        for (int i = 1; i < ordered.size(); i++) {
            JobChecks.require(!ordered.get(i).overlaps(ordered.get(i - 1)), PATH + "slots");
        }
        return ordered;
    }

    /** 직접 입력한 기타 과목명은 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "JobConditions[가림]";
    }
}
