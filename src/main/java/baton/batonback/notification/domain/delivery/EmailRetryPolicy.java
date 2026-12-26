package baton.batonback.notification.domain.delivery;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 일시적 실패가 확인된 시각부터 차례대로 기다린다. 간격 개수가 추가 시도 횟수다. */
public record EmailRetryPolicy(List<Duration> delays) {

    /** 잘못된 설정이 무한 재시도나 즉시 재전송으로 이어지지 않도록 기동 시 검증한다. */
    public EmailRetryPolicy {
        delays = List.copyOf(delays);
        if (delays.stream().anyMatch(delay -> !delay.isPositive())) {
            throw new IllegalArgumentException("이메일 재시도 간격은 양수여야 합니다.");
        }
    }

    /** 첫 실패는 첫 간격을 적용하고, 남은 간격이 없으면 자동 시도를 종료한다. */
    public Optional<Instant> next(int attempts, Instant failedAt) {
        if (attempts < 1) throw new IllegalArgumentException("발송 시도가 필요합니다.");
        if (attempts > delays.size()) return Optional.empty();
        return Optional.of(failedAt.plus(delays.get(attempts - 1)));
    }
}
