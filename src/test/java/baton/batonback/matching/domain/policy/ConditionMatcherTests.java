package baton.batonback.matching.domain.policy;

import baton.batonback.matching.domain.policy.ConditionMatch.Difference;
import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.ConditionMatch.Reason;
import baton.batonback.matching.domain.policy.InstructorCriteria.SubjectGrade;
import baton.batonback.matching.domain.policy.WeeklySchedule.Slot;
import baton.batonback.matching.domain.policy.WorkPeriod.Type;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 기본적으로 일치하는 공고와 강사에서 각 테스트의 비교 항목만 바꾼다. */
class ConditionMatcherTests {

    private static final LocalDate START = LocalDate.of(2027, 1, 4);
    private static final String DISTRICT = "4719000000";
    private static final String TOWN = "4719010100";
    private static final WeeklySchedule HOURS = new WeeklySchedule(List.of(new Slot(1, 960, 1200)));

    private Set<String> subjects = Set.of("MATH");
    private Set<String> grades = Set.of("M1");
    private Set<SubjectGrade> teaching = Set.of(new SubjectGrade("MATH", "M1"));
    private Set<String> workTypes = Set.of("REGULAR");
    private Set<String> regions = Set.of(TOWN);
    private WeeklySchedule availableHours = HOURS;
    private WorkPeriod requested = new WorkPeriod(Type.LONG, START, false, null);
    private WorkPeriod available = requested;
    private String unit = "HOURLY";
    private long payMax = 25_000;
    private Map<String, Long> minimumPay = Map.of("HOURLY", 25_000L);
    private int careerMonths = 12;
    private Set<String> requiredDuties = Set.of("MATERIALS");
    private Set<String> availableDuties = Set.of("MATERIALS", "STUDENT_COUNSEL");
    private Set<String> jobNegotiable = Set.of();
    private Set<String> instructorNegotiable = Set.of();

    /** 공고의 최소 경력은 12개월로 둔다. 두 입력 모두 회원 정보 없이 구성한다. */
    private ConditionMatch compare() {
        var job = new JobCriteria(subjects, grades, "REGULAR", TOWN, DISTRICT, HOURS, requested,
                unit, payMax, 12, requiredDuties, jobNegotiable);
        var instructor = new InstructorCriteria(teaching, workTypes, regions, availableHours, available,
                minimumPay, careerMonths, availableDuties, instructorNegotiable);
        return ConditionMatcher.compare(job, instructor);
    }

    /** 추천 제외를 화면에 표시할 확인 필요 등급과 구별한다. */
    private void assertExcluded(Reason reason) {
        var result = compare();
        assertThat(result.eligible()).isFalse();
        assertThat(result.grade()).isEmpty();
        assertThat(result.differences()).contains(new Difference(reason, true));
    }

    /** 불일치가 있어도 조정할 수 있는 한 항목이면 확인 대상으로 남긴다. */
    private void assertReview(Reason reason) {
        var result = compare();
        assertThat(result.eligible()).isTrue();
        assertThat(result.grade()).contains(Grade.CHECK_NEEDED);
        assertThat(result.differences()).containsExactly(new Difference(reason, false));
    }

    /** 공고가 선택한 모든 과목과 수강 대상 조합을 가르칠 수 있어야 일치한다. */
    @Test
    void allSubjectGradePairsAreRequiredForExactMatch() {
        subjects = Set.of("MATH", "ENGLISH");
        grades = Set.of("M1", "M2");
        teaching = Set.of(new SubjectGrade("MATH", "M1"), new SubjectGrade("MATH", "M2"),
                new SubjectGrade("ENGLISH", "M1"), new SubjectGrade("ENGLISH", "M2"));
        var result = compare();
        assertThat(result.grade()).contains(Grade.EXACT);
        assertThat(result.differences()).isEmpty();
    }

    /** 중1 영어와 고2 수학을 맡는 강사가 중1 수학도 맡을 수 있다고 추론하지 않는다. */
    @Test
    void separateSubjectAndGradeMatchesDoNotCount() {
        teaching = Set.of(new SubjectGrade("ENGLISH", "M1"), new SubjectGrade("MATH", "H2"));
        jobNegotiable = instructorNegotiable = Set.of("teaching");
        assertExcluded(Reason.NO_COMMON_TEACHING);
    }

    /** 하나라도 빠진 조합이 있으면 양측 중 한쪽의 협의 설정이 필요하다. */
    @Test
    void partialTeachingNeedsNegotiation() {
        subjects = Set.of("MATH", "ENGLISH");
        assertExcluded(Reason.PARTIAL_TEACHING);
        jobNegotiable = Set.of("teaching");
        assertReview(Reason.PARTIAL_TEACHING);
    }

    /** 기타 과목은 동일 대상의 OTHER끼리도 실제 수업을 확인해야 한다. */
    @Test
    void otherSubjectNeedsReviewAndIsNotAWildcard() {
        subjects = Set.of("OTHER");
        assertExcluded(Reason.NO_COMMON_TEACHING);
        teaching = Set.of(new SubjectGrade("OTHER", "M1"));
        assertReview(Reason.OTHER_SUBJECT);
    }

    /** 한쪽 이상 협의해야 부분 일치가 가능하고, 교집합이 없으면 항상 제외된다. */
    @Test
    void scheduleNeedsRealOverlapEvenWhenNegotiable() {
        availableHours = new WeeklySchedule(List.of(new Slot(1, 1199, 1320)));
        assertExcluded(Reason.PARTIAL_TIME);
        instructorNegotiable = Set.of("schedule");
        assertReview(Reason.PARTIAL_TIME);
        availableHours = new WeeklySchedule(List.of(new Slot(1, 1200, 1320)));
        assertExcluded(Reason.NO_COMMON_TIME);
    }

    /** 월급 등 다른 금액도 등록되어 있으면 해당 단위의 금액만 본다. */
    @ParameterizedTest
    @CsvSource({"HOURLY, 25000", "MONTHLY, 2000000", "PER_LESSON, 50000"})
    void comparesOnlyRequestedPayUnit(String requestedUnit, long maximum) {
        unit = requestedUnit;
        payMax = maximum;
        minimumPay = Map.of("HOURLY", 25_000L, "MONTHLY", 2_000_000L, "PER_LESSON", 50_000L);
        assertThat(compare().grade()).contains(Grade.EXACT);
        minimumPay = Map.of(requestedUnit.equals("MONTHLY") ? "HOURLY" : "MONTHLY", 1L);
        jobNegotiable = instructorNegotiable = Set.of("pay");
        assertExcluded(Reason.PAY_UNIT_MISSING);
    }

    /** 10% 경계는 상한을 기준으로 원 단위까지 정확해야 한다. */
    @ParameterizedTest
    @CsvSource({"24000, EXACT", "25000, EXACT", "25001, PAY_NEAR", "27500, PAY_NEAR", "27501, CHECK_NEEDED"})
    void payRangeUsesInclusiveTenPercentThreshold(long minimum, Grade expected) {
        minimumPay = Map.of(unit, minimum);
        instructorNegotiable = Set.of("pay");
        assertThat(compare().grade()).contains(expected);
    }

    /** 소수점 경계와 큰 정수에서도 희망액을 반올림하거나 곱셈으로 넘치게 하지 않는다. */
    @Test
    void fractionalThresholdAndLargeValuesAreComparedExactly() {
        jobNegotiable = Set.of("pay");
        payMax = 25_009;
        minimumPay = Map.of(unit, 27_510L);
        assertReview(Reason.PAY_ABOVE_TEN_PERCENT);
        payMax = Long.MAX_VALUE - 1;
        minimumPay = Map.of(unit, Long.MAX_VALUE);
        assertThat(compare().grade()).contains(Grade.PAY_NEAR);
    }

    /** 급여 차이가 1원이어도 양쪽에서 모두 필수로 두면 제외한다. */
    @Test
    void smallGapDoesNotOverrideRequiredPay() {
        minimumPay = Map.of(unit, 25_001L);
        assertExcluded(Reason.PAY_WITHIN_TEN_PERCENT);
        minimumPay = Map.of(unit, 30_000L);
        assertExcluded(Reason.PAY_ABOVE_TEN_PERCENT);
    }

    /** 급여 외에도 차이가 있으면 두 사유를 보존한다. 필수 조건 충돌은 등급보다 우선한다. */
    @Test
    void keepsAllDifferencesWhenPayIsClose() {
        minimumPay = Map.of(unit, 27_000L);
        jobNegotiable = Set.of("pay");
        careerMonths = 11;
        assertExcluded(Reason.CAREER);
        jobNegotiable = Set.of("pay", "career");
        var result = compare();
        assertThat(result.grade()).contains(Grade.CHECK_NEEDED);
        assertThat(result.differences()).containsExactlyInAnyOrder(
                new Difference(Reason.PAY_WITHIN_TEN_PERCENT, false), new Difference(Reason.CAREER, false));
    }

    /** 동 단위 선택과 시군구 전체 선택은 다르며 지역 협의는 강사만 설정한다. */
    @Test
    void districtIncludesItsTownsButNotTheReverse() {
        regions = Set.of(DISTRICT);
        assertThat(compare().grade()).contains(Grade.EXACT);
        regions = Set.of("4719010200");
        jobNegotiable = Set.of("region");
        assertExcluded(Reason.REGION);
        instructorNegotiable = Set.of("region");
        assertReview(Reason.REGION);
    }

    /** 입력한 경력이 부족할 때 원장의 협의 설정만 허용한다. */
    @Test
    void onlyOwnerCanRelaxRequiredExperience() {
        careerMonths = 0;
        instructorNegotiable = Set.of("career");
        assertExcluded(Reason.CAREER);
        jobNegotiable = Set.of("career");
        assertReview(Reason.CAREER);
    }

    /** 강사가 선택한 수업 형태 중 하나가 맞거나 형태 자체를 협의하는 경우만 허용한다. */
    @Test
    void workTypeIsIndependentOfTeachingFlexibility() {
        workTypes = Set.of("PART_TIME", "SPECIAL");
        jobNegotiable = Set.of("teaching");
        assertExcluded(Reason.WORK_TYPE);
        workTypes = Set.of("NEGOTIABLE");
        assertThat(compare().grade()).contains(Grade.EXACT);
        workTypes = Set.of("PART_TIME", "REGULAR");
        assertThat(compare().grade()).contains(Grade.EXACT);
    }

    /** 필수 업무 전부를 맡아야 하며, 업무 없음은 강사의 추가 역량과 무관하다. */
    @Test
    void extraDutiesAreComparedAsRequirements() {
        requiredDuties = Set.of("MATERIALS", "PARENT_COUNSEL");
        assertExcluded(Reason.DUTIES);
        instructorNegotiable = Set.of("duties");
        assertReview(Reason.DUTIES);
        requiredDuties = Set.of("NONE");
        assertThat(compare().grade()).contains(Grade.EXACT);
        requiredDuties = Set.of();
        assertThat(compare().grade()).contains(Grade.EXACT);
    }

    /** 한쪽이 기간 종류를 협의로 설정하면 장기와 단기 모두 일치한다. */
    @Test
    void termAcceptsExplicitFlexibility() {
        requested = new WorkPeriod(Type.SHORT, START, false, START.plusMonths(1));
        assertExcluded(Reason.PERIOD_TYPE);
        jobNegotiable = Set.of("term");
        assertReview(Reason.PERIOD_TYPE);
        available = new WorkPeriod(Type.NEGOTIABLE, null, true, null);
        assertThat(compare().grade()).contains(Grade.EXACT);
    }

    /** 실제 시작 가능일이 늦으면 시작일 자체의 협의 여부를 따로 본다. */
    @Test
    void delayedStartUsesStartNegotiation() {
        available = new WorkPeriod(Type.LONG, START.plusDays(1), false, null);
        assertExcluded(Reason.START_DATE);
        requested = new WorkPeriod(Type.LONG, START, true, null);
        assertReview(Reason.START_DATE);
        requested = new WorkPeriod(Type.LONG, START, false, null);
        available = new WorkPeriod(Type.LONG, START.plusDays(1), true, null);
        assertReview(Reason.START_DATE);
    }

    /** 단기 종료일은 강사에게만 선택 입력이다. */
    @Test
    void onlyInstructorCanOmitShortTermEnd() {
        available = new WorkPeriod(Type.SHORT, START, false, null);
        requested = new WorkPeriod(Type.SHORT, START, false, START.plusDays(6));
        assertThat(compare().grade()).contains(Grade.EXACT);
        requested = new WorkPeriod(Type.SHORT, START, false, null);
        assertThatThrownBy(this::compare).isInstanceOf(IllegalArgumentException.class);
    }

    /** 단기 마지막 날까지 가능하면 일치하고 하루라도 짧으면 원장이 조정해야 한다. */
    @Test
    void shortTermComparesInclusiveEnd() {
        requested = new WorkPeriod(Type.SHORT, START, false, START.plusDays(30));
        available = new WorkPeriod(Type.SHORT, START.minusDays(3), false, START.plusDays(30));
        assertThat(compare().grade()).contains(Grade.EXACT);
        available = new WorkPeriod(Type.SHORT, START, false, START.plusDays(29));
        assertExcluded(Reason.END_DATE);
        jobNegotiable = Set.of("term");
        assertReview(Reason.END_DATE);
    }

    /** 날짜 조율로만 근무가 가능하다면 한쪽에 날짜가 비었어도 조건 일치로 표시하지 않는다. */
    @Test
    void proposedStartOutsideOtherWindowNeedsReview() {
        requested = new WorkPeriod(Type.SHORT, null, true, START.plusDays(5));
        available = new WorkPeriod(Type.SHORT, START.plusDays(6), true, START.plusDays(8));
        assertReview(Reason.START_DATE);
        requested = new WorkPeriod(Type.NEGOTIABLE, START, true, null);
        available = new WorkPeriod(Type.SHORT, START.minusDays(6), false, START.minusDays(1));
        assertReview(Reason.START_DATE);
    }

    /** 요일과 과목의 부분 일치에 협의 의향이 있어도 완전 불일치인 급여 단위는 우선한다. */
    @Test
    void preservesBothNegotiableAndBlockingReasons() {
        subjects = Set.of("ENGLISH", "MATH");
        availableHours = new WeeklySchedule(List.of(new Slot(1, 1020, 1200)));
        minimumPay = Map.of("MONTHLY", 3_000_000L);
        jobNegotiable = Set.of("schedule");
        instructorNegotiable = Set.of("teaching", "pay");
        var result = compare();
        assertThat(result.grade()).isEmpty();
        assertThat(result.differences()).containsExactlyInAnyOrder(
                new Difference(Reason.PARTIAL_TEACHING, false),
                new Difference(Reason.PARTIAL_TIME, false),
                new Difference(Reason.PAY_UNIT_MISSING, true));
    }

    /** 양쪽의 근무 가능 기간이 완전히 떨어져 있으면 기간 유형 조정만으로 추천하지 않는다. */
    @Test
    void disjointDatesExcludeEitherDirection() {
        requested = new WorkPeriod(Type.SHORT, START, false, START.plusDays(5));
        available = new WorkPeriod(Type.SHORT, START.plusDays(6), false, START.plusDays(7));
        jobNegotiable = Set.of("term");
        assertExcluded(Reason.NO_COMMON_PERIOD);
        available = new WorkPeriod(Type.SHORT, START.minusDays(6), false, START.minusDays(1));
        assertExcluded(Reason.NO_COMMON_PERIOD);
    }
}
