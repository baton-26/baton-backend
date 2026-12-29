package baton.batonback.matching.application.query;

import baton.batonback.shared.BusinessException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 긴급 경계, 집계와 커서의 시간 순서를 DB와 별개로 검증한다. */
class WorkPageTests {
    private static final Instant NOW = Instant.parse("2026-12-29T03:00:00Z");

    /** 신고와 실패는 한 시간, 나머지는 하루를 채우는 바로 그 순간에 긴급해진다. */
    @Test
    void checksEveryThresholdAndFiltersBeforeCounting() {
        for (var type : WorkType.values()) {
            long seconds = switch (type) {
                case REPORT, EMAIL_FAILURE -> 3600;
                default -> 86400;
            };
            var page = new WorkPage.Collector(NOW, true, null, null, 1);
            var id = UUID.randomUUID();
            page.accept(type, id, null, NOW.minusSeconds(seconds));
            page.accept(type, UUID.randomUUID(), null, NOW.minusSeconds(seconds).plusNanos(1000));
            var result = page.result();
            assertThat(result.totalCount()).isOne();
            assertThat(result.urgentCount()).isOne();
            assertThat(result.countsByType().get(type)).isEqualTo(new WorkPage.Counts(1, 1));
            assertThat(result.items().getFirst().id()).isEqualTo(id);
            assertThat(result.items().getFirst().elapsedMinutes()).isEqualTo(seconds / 60);
            assertThat(result.nextCursor()).isNull();
        }
    }

    /** 같은 마감 시각에도 삭제된 기준 행을 재조회하지 않고 뒤쪽 유형과 UUID를 이어 읽는다. */
    @Test
    void pagesAcrossEqualTimesAndDifferentTypes() {
        var first = new WorkPage.Collector(NOW, null, null, null, 1);
        var since = NOW.minusSeconds(3500);
        var low = new UUID(0, 1);
        var high = new UUID(0, 2);
        first.accept(WorkType.REPORT, high, "RPT-002", since);
        first.accept(WorkType.REPORT, low, "RPT-001", since);
        first.accept(WorkType.EMAIL_FAILURE, high, null, since);
        var start = first.result();
        assertThat(start.items().getFirst().type()).isEqualTo(WorkType.EMAIL_FAILURE);
        assertThat(start.totalCount()).isEqualTo(3);
        assertThat(start.urgentCount()).isZero();

        var next = new WorkPage.Collector(NOW.plusSeconds(100), null, null, start.nextCursor(), 2);
        next.accept(WorkType.REPORT, high, "RPT-002", since);
        next.accept(WorkType.REPORT, low, "RPT-001", since);
        var end = next.result();
        assertThat(end.items()).extracting(WorkPage.Item::id).containsExactly(low, high);
        assertThat(end.urgentCount()).isEqualTo(2);
        assertThat(end.nextCursor()).isNull();
    }

    /** 해석할 수 없는 URL 값은 조회를 시작하기 전에 거부한다. */
    @Test
    void rejectsMalformedCursorAndOversizeSearch() {
        for (var cursor : new String[]{"bad!", "YWJjfGFiY3xhYmM", "A".repeat(161)}) {
            assertThatThrownBy(() -> new WorkPage.Collector(NOW, null, "", cursor, 1))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> new WorkPage.Collector(NOW, null, "1".repeat(65), null, 1))
                .isInstanceOf(BusinessException.class);
    }
}
