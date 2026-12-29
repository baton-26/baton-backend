package baton.batonback.matching.application.query;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;

/** 한 요청의 검색 조건에 맞는 모든 업무를 집계하고 표시할 한 페이지만 반환한다. */
public record WorkPage(List<Item> items, String nextCursor, long totalCount, long urgentCount,
        Map<WorkType, Counts> countsByType) {

    /** id는 이동할 대상의 UUID다. 공개 번호가 없는 검수·발송 건은 number가 비어 있다. */
    public record Item(WorkType type, UUID id, String number, String destination, Instant waitingSince,
            long elapsedMinutes, Instant urgentAt, boolean urgent, String errorCode) {}

    /** 검색 결과가 없는 유형도 0건으로 응답한다. */
    public record Counts(long totalCount, long urgentCount) {

        /** 다음 페이지에 표시될 건도 유형별 집계에는 포함한다. */
        Counts add(boolean urgent) {
            return new Counts(totalCount + 1, urgentCount + (urgent ? 1 : 0));
        }
    }

    /** 긴급 전환 시각은 시간이 흘러도 바뀌지 않는다. 동시 접수는 유형과 식별자로 구분한다. */
    private record Position(Instant urgentAt, WorkType type, UUID id) {
        private static final Comparator<Position> ORDER = Comparator.comparing(Position::urgentAt)
                .thenComparing(p -> p.type().name()).thenComparing(Position::id);

        /** 직전 업무가 처리된 뒤에도 그 행을 다시 조회할 필요가 없다. */
        String encode() {
            var value = urgentAt + "|" + type + "|" + id;
            return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }

        /** 결과 집합에 접근하기 전에 유효하지 않은 커서를 거절한다. */
        static Position decode(String cursor) {
            if (cursor == null) return null;
            if (cursor.length() > 160) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            try {
                var value = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
                var fields = value.split("[|]", -1);
                if (fields.length == 3) {
                    var position = new Position(Instant.parse(fields[0]), WorkType.valueOf(fields[1]),
                            UUID.fromString(fields[2]));
                    if (position.encode().equals(cursor)) return position;
                }
            } catch (IllegalArgumentException | DateTimeException invalid) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
    }

    /** 일괄 조회 결과에서 시간순 상위 size + 1건만 메모리에 보관한다. */
    static final class Collector {
        private final Instant now;
        private final Boolean urgentFilter;
        private final String keyword;
        private final Position after;
        private final int limit;
        private final EnumMap<WorkType, Counts> counts = new EnumMap<>(WorkType.class);
        private static final Comparator<Item> ORDER = Comparator.comparing(
                item -> new Position(item.urgentAt(), item.type(), item.id()), Position.ORDER);
        private final PriorityQueue<Item> page = new PriorityQueue<>(ORDER.reversed());

        /** 한 조회 도중 긴급 여부나 경과 분이 바뀌지 않도록 기준 시각을 고정한다. */
        Collector(Instant now, Boolean urgent, String query, String cursor, int size) {
            this.now = now;
            this.urgentFilter = urgent;
            if (query != null && query.length() > 64) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            keyword = query == null ? "" : query.strip().toUpperCase(Locale.ROOT);
            after = Position.decode(cursor);
            limit = Slice.limit(size);
            for (WorkType type : WorkType.values()) counts.put(type, new Counts(0, 0));
        }

        /** 발송 실패 이외의 업무에는 내부 처리 사유를 넣지 않는다. */
        void accept(WorkType type, UUID id, String number, Instant since) {
            accept(type, id, number, since, null);
        }

        /** 검색과 긴급도 필터를 먼저 적용하고 커서 이전의 건도 전체 수에 포함한다. */
        void accept(WorkType type, UUID id, String number, Instant since, String errorCode) {
            if (!matches(type, id, number)) return;
            var urgentAt = since.plus(type.threshold());
            boolean urgent = !now.isBefore(urgentAt);
            if (urgentFilter != null && urgent != urgentFilter) return;
            counts.put(type, counts.get(type).add(urgent));
            if (after != null && Position.ORDER.compare(new Position(urgentAt, type, id), after) <= 0) return;

            long minutes = Math.max(0, Duration.between(since, now).toMinutes());
            page.add(new Item(type, id, number, type.destination(), since, minutes, urgentAt, urgent, errorCode));
            if (page.size() > limit) page.remove();
        }

        /** 원문과 회원 정보는 검색하지 않으며 전체 UUID로도 정확한 한 건을 찾을 수 있다. */
        private boolean matches(WorkType type, UUID id, String number) {
            return keyword.isEmpty() || type.matches(keyword)
                    || (number != null && number.contains(keyword))
                    || id.toString().equalsIgnoreCase(keyword);
        }

        /** 한 건을 더 찾았으면 마지막으로 표시한 업무를 기준으로 다음 커서를 발급한다. */
        WorkPage result() {
            boolean more = page.size() == limit;
            var items = page.stream().sorted(ORDER).limit(limit - 1).toList();
            String cursor = null;
            if (more) {
                var last = items.getLast();
                cursor = new Position(last.urgentAt(), last.type(), last.id()).encode();
            }
            long total = counts.values().stream().mapToLong(Counts::totalCount).sum();
            long urgent = counts.values().stream().mapToLong(Counts::urgentCount).sum();
            return new WorkPage(items, cursor, total, urgent, Map.copyOf(counts));
        }
    }
}
