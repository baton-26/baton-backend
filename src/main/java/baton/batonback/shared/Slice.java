package baton.batonback.shared;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** 한 번에 한 페이지를 제공한다. 다음 요청의 기준점은 마지막으로 표시한 항목이다. */
public record Slice<T>(List<T> items, String nextCursor) {

    /** 한 건을 더 읽어 실제로 다음 페이지가 있는 경우에만 커서를 제공한다. */
    public static <T> Slice<T> from(List<T> rows, int size, Function<T, UUID> id) {
        if (rows.size() <= size) {
            return new Slice<>(List.copyOf(rows), null);
        }
        return new Slice<>(List.copyOf(rows.subList(0, size)), id.apply(rows.get(size - 1)).toString());
    }

    /** 목록을 조회하기 전에 상한과 하한을 확인한다. */
    public static int limit(int size) {
        if (size < 1 || size > 50) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        return size + 1;
    }
}
