package baton.batonback.instructor.domain;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** 추천을 다시 계산해야 하는 값만 모은다. 수업 소개와 일정 메모는 밖에 둔다. */
public record Preferences(Integer careerMonths, String termType, LocalDate availableFrom,
        Boolean startNegotiable, LocalDate availableUntil, List<String> workTypes,
        Long minHourlyPay, Long minMonthlyPay, Long minLessonPay, List<String> extraDuties,
        String otherSubjectName, Map<String, String> adjustments, List<SubjectGrade> teaching,
        List<String> regions, List<WeeklySlot> slots) {

    private static final Set<String> SUBJECTS = Set.of("KOREAN", "ENGLISH", "MATH", "SCIENCE", "SOCIAL",
            "ESSAY", "MUSIC", "ART", "SPORTS", "OTHER");
    private static final Set<String> GRADES = Set.of("ELEM_LOW", "ELEM_HIGH", "M1", "M2", "M3",
            "H1", "H2", "H3", "ADULT");
    private static final Set<String> WORK = Set.of("REGULAR", "PART_TIME", "SPECIAL", "SUBSTITUTE", "NEGOTIABLE");
    private static final Set<String> DUTIES = Set.of("MATERIALS", "STUDENT_COUNSEL", "PARENT_COUNSEL",
            "STUDY_MANAGEMENT", "NONE");
    private static final Set<String> CONDITIONS = Set.of("teaching", "region", "schedule", "pay", "duties");

    /** 입력 순서 차이만으로 조건 버전이 올라가지 않게 정렬하고 변환한다. */
    public Preferences {
        startNegotiable = Boolean.TRUE.equals(startNegotiable);
        workTypes = sorted(workTypes, "workTypes", WORK.size(), Comparator.naturalOrder());
        extraDuties = sorted(extraDuties, "extraDuties", DUTIES.size(), Comparator.naturalOrder());
        regions = sorted(regions, "regions", 100, Comparator.naturalOrder());
        teaching = sorted(teaching, "teaching", SUBJECTS.size() * GRADES.size(),
                Comparator.comparing(SubjectGrade::subjectCode, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(SubjectGrade::gradeCode, Comparator.nullsLast(Comparator.naturalOrder())));
        slots = sorted(slots, "slots", 100, Comparator.comparingInt(WeeklySlot::weekday)
                .thenComparingInt(WeeklySlot::startMin));
        ProfileChecks.require(adjustments == null || adjustments.values().stream().noneMatch(Objects::isNull),
                "adjustments");
        adjustments = adjustments == null ? Map.of() : Map.copyOf(adjustments);
        otherSubjectName = otherSubjectName == null || otherSubjectName.isBlank() ? null : otherSubjectName.strip();
    }

    /** 아직 입력하지 않은 프로필의 초기 값이다. */
    public static Preferences blank() {
        return new Preferences(null, null, null, false, null, List.of(), null, null, null,
                List.of(), null, Map.of(), List.of(), List.of(), List.of());
    }

    /** 임시저장도 지원하지 않는 코드, 시간 중복과 식별 정보 입력은 거부한다. */
    public void validate() {
        ProfileChecks.require(careerMonths == null || careerMonths >= 0 && careerMonths <= 491, "careerMonths");
        ProfileChecks.require(termType == null || Set.of("LONG", "SHORT", "NEGOTIABLE").contains(termType), "termType");
        ProfileChecks.require(availableUntil == null || "SHORT".equals(termType)
                && (availableFrom == null || !availableUntil.isBefore(availableFrom)), "availableUntil");
        ProfileChecks.require(WORK.containsAll(workTypes)
                && (!workTypes.contains("NEGOTIABLE") || workTypes.size() == 1), "workTypes");
        ProfileChecks.require(DUTIES.containsAll(extraDuties)
                && (!extraDuties.contains("NONE") || extraDuties.size() == 1), "extraDuties");
        ProfileChecks.require(Stream.of(minHourlyPay, minMonthlyPay, minLessonPay)
                .filter(Objects::nonNull).allMatch(amount -> amount > 0), "pay");
        ProfileChecks.require(CONDITIONS.containsAll(adjustments.keySet()) && adjustments.values().stream()
                .allMatch(value -> "REQUIRED".equals(value) || "NEGOTIABLE".equals(value)), "adjustments");
        for (var pair : teaching) {
            ProfileChecks.require(pair.subjectCode() != null && pair.gradeCode() != null
                    && SUBJECTS.contains(pair.subjectCode()) && GRADES.contains(pair.gradeCode()), "teaching");
        }
        ProfileChecks.require(otherSubjectName == null || hasOther()
                && otherSubjectName.codePoints().noneMatch(Character::isISOControl), "otherSubjectName");
        ProfileChecks.anonymous("otherSubjectName", otherSubjectName, 20);
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            slot.validate();
            ProfileChecks.require(i == 0 || !slot.overlaps(slots.get(i - 1)), "slots");
        }
    }

    /** 구직을 시작하거나 구직 상태를 유지하려면 필수 조건이 모두 유효해야 한다. */
    public boolean complete(LocalDate today) {
        return !teaching.isEmpty() && (!hasOther() || otherSubjectName != null)
                && careerMonths != null && !regions.isEmpty() && !slots.isEmpty()
                && !workTypes.isEmpty() && termType != null && (startNegotiable || availableFrom != null)
                && (availableUntil == null || !availableUntil.isBefore(today))
                && (minHourlyPay != null || minMonthlyPay != null || minLessonPay != null)
                && adjustments.keySet().equals(CONDITIONS);
    }

    /** 하나의 기타 과목에 여러 담당 대상을 지정할 수 있다. */
    private boolean hasOther() {
        return teaching.stream().anyMatch(pair -> "OTHER".equals(pair.subjectCode()));
    }

    /** 유효하지 않은 중복과 지나치게 긴 배열을 DB 저장 전에 차단한다. */
    private static <T> List<T> sorted(List<T> values, String field, int max, Comparator<T> order) {
        if (values == null) {
            return List.of();
        }
        ProfileChecks.require(values.size() <= max && values.stream().noneMatch(Objects::isNull)
                && values.stream().distinct().count() == values.size(), field);
        return values.stream().sorted(order).toList();
    }

    /** 익명 입력이라도 로그에 조건을 복사하지 않는다. */
    @Override
    public String toString() {
        return "Preferences[가림]";
    }
}
