package baton.batonback.job.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 저장 방식과 관계없이 지켜야 하는 원장 초안의 규칙이다. */
class JobDraftTests {

    private static final Instant NOW = Instant.parse("2026-12-20T09:00:00Z");

    /** 빈 초안은 제목이나 과목이 없어도 저장하고, 다음에 작성할 항목을 알려 준다. */
    @Test
    void incompleteJobCanBeSaved() {
        var draft = create(JobDetails.empty());
        assertThat(draft.details().missingFields()).contains("details.title", "details.conditions.grades",
                "details.conditions.startOn", "details.conditions.adjustments.career");
        assertThat(draft.details().boardVisible()).isFalse();
        assertThat(draft.conditionVersion()).isOne();
        assertThat(draft.conditionChangedAt()).isNull();
    }

    /** 기타 과목은 선택만 먼저 할 수 있고 이름은 해당 과목을 선택해야 입력할 수 있다. */
    @Test
    void acceptsUnfinishedOtherSubjectAndRejectsUnrelatedName() {
        var pending = create(form(List.of("OTHER"), null, List.of(), Map.of()));
        assertThat(pending.details().missingFields()).contains("details.conditions.otherSubjectName");
        var done = create(form(List.of("OTHER", "SPORTS"), "무용", List.of(), Map.of()));
        assertThat(done.details().missingFields()).doesNotContain("details.conditions.otherSubjectName");
        assertThatThrownBy(() -> create(form(List.of("SPORTS"), "무용", List.of(), Map.of())))
                .isInstanceOf(BusinessException.class);
    }

    /** 첫날 자정과 마지막 날 자정까지 허용하고, 입력 순서는 버전에 영향을 주지 않는다. */
    @Test
    void reorderingIsNotAChangeButNegotiabilityIs() {
        var monday = new JobSlot(1, 0, 60);
        var sunday = new JobSlot(7, 1380, 1440);
        var first = create(form(List.of("ART", "MUSIC"), null, List.of(sunday, monday), Map.of("pay", "REQUIRED")));
        var reordered = form(List.of("MUSIC", "ART"), null, List.of(monday, sunday), Map.of("pay", "REQUIRED"));
        var next = first.replace(0, reordered, NOW, value -> false, id -> true);
        assertThat(next.conditionVersion()).isOne();
        assertThat(next.conditionChangedAt()).isNull();
        var negotiable = form(List.of("MUSIC", "ART"), null, List.of(monday, sunday), Map.of("pay", "NEGOTIABLE"));
        var changed = next.replace(0, negotiable, NOW.plusSeconds(10), value -> false, id -> true);
        assertThat(changed.conditionVersion()).isEqualTo(2);
        assertThat(changed.conditionChangedAt()).isEqualTo(NOW.plusSeconds(10));
    }

    /** 마감일은 한국 날짜를 기준으로 고정된 시작일 당일까지 허용한다. */
    @Test
    void deadlineUsesKoreanCalendar() {
        var conditions = new JobConditions(null, null, null, null, null, null, "LONG",
                LocalDate.parse("2027-01-04"), false, null, null, null, null, null, null, null);
        Instant midnight = Instant.parse("2027-01-04T15:00:00Z");
        create(new JobDetails(null, null, midnight.minusSeconds(1), false, null, null, conditions));
        assertThatThrownBy(() -> create(new JobDetails(null, null, midnight, false, null, null, conditions)))
                .isInstanceOf(BusinessException.class);
    }

    /** 자정은 0분으로 명시할 때만 허용한다. */
    @Test
    void malformedOrOverlappingIntervalsAreRejected() {
        for (var slot : List.of(new JobSlot(8, 10, 30), new JobSlot(4, null, 20),
                new JobSlot(3, 20, 20), new JobSlot(2, 1200, 1441), new JobSlot(1, -1, 60))) {
            assertThatThrownBy(() -> form(List.of(), null, List.of(slot), Map.of()))
                    .isInstanceOf(BusinessException.class);
        }
        var overlap = List.of(new JobSlot(2, 100, 180), new JobSlot(2, 30, 110));
        assertThatThrownBy(() -> form(List.of(), null, overlap, Map.of())).isInstanceOf(BusinessException.class);
    }

    /** 표시 문구를 위장해도 익명 검사에 실패한 원문은 오류에 복사하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"０１０ １２３４ ５６７８", "연락처 010-1234-5678", "오픈 채팅 https://example.invalid",
            "카카오톡 아이디", "바 톤 학 원", "a@example.invalid"})
    void rejectsIdentifyingText(String title) {
        assertThatThrownBy(() -> create(new JobDetails(title, 1, null, false, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo(CommonErrorCode.REQUEST_INVALID);
                    assertThat(failure.violations().getFirst().code()).isEqualTo("IDENTIFYING_TEXT");
                    assertThat(failure.violations().toString()).doesNotContain(title);
                });
    }

    /** 조건 이름과 허용 값은 양쪽 모두 확인한다. */
    @Test
    void unsupportedAdjustmentsFail() {
        for (var adjustments : List.of(Map.of("contact", "REQUIRED"), Map.of("term", "NOW"))) {
            assertThatThrownBy(() -> create(form(List.of(), null, List.of(), adjustments)))
                    .isInstanceOf(BusinessException.class);
        }
    }

    /** 저장소에 의존하지 않는 테스트용 공고를 생성한다. */
    private JobRequest create(JobDetails details) {
        return JobRequest.create(UUID.randomUUID(), details, NOW, value -> false, id -> true);
    }

    /** 현재 검증 대상 외에는 미입력으로 둔다. */
    private JobDetails form(List<String> subjects, String other, List<JobSlot> slots, Map<String, String> adjustments) {
        var conditions = new JobConditions(subjects, other, List.of("ADULT"), null, null, slots, null, null,
                true, null, null, null, null, null, null, adjustments);
        return new JobDetails(null, null, null, false, null, null, conditions);
    }
}
