package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.EmailResendLimiter;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.EmailAddress;
import baton.batonback.shared.BusinessException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** 목적별로 이메일 또는 회원의 허용된 발송 시각을 최근 24시간 동안 최대 5개 보관한다. */
@Component
class RedisEmailResendLimiter implements EmailResendLimiter {

    private static final Duration MIN_INTERVAL = Duration.ofMinutes(1);
    private static final Duration WINDOW = Duration.ofHours(24);
    private static final int MAX_RESENDS = 5;

    // 검사와 기록을 한 번에 실행한다. 거절한 요청은 횟수에 넣지 않고 만료도 연장하지 않는다.
    private static final RedisScript<Long> RESERVE = RedisScript.of("""
            if ARGV[5] == '0' then return 0 end
            local now, interval = tonumber(ARGV[1]), tonumber(ARGV[2])
            local window, limit = tonumber(ARGV[3]), tonumber(ARGV[4])
            for _, key in ipairs(KEYS) do
                redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
                if redis.call('ZCARD', key) >= limit then return 0 end
                local latest = redis.call('ZREVRANGE', key, 0, 0, 'WITHSCORES')
                if latest[2] and now - tonumber(latest[2]) < interval then return 0 end
            end
            for _, key in ipairs(KEYS) do
                redis.call('ZADD', key, now, ARGV[1])
                redis.call('PEXPIRE', key, window)
            end
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    /** 로그인 기록에도 사용하는 메모리 전용 Redis 연결을 받는다. */
    RedisEmailResendLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** {@inheritDoc} */
    @Override
    public boolean tryAcquire(EmailAddress email, Instant now, boolean registered) {
        return reserve(List.of(keyFor(email)), now, registered);
    }

    /** {@inheritDoc} */
    @Override
    public boolean tryPasswordReset(EmailAddress email, Instant now, boolean registered) {
        return reserve(List.of("reset:" + keyFor(email)), now, registered);
    }

    /** 계정을 바꿔 한 주소로 보내거나 주소만 바꿔 반복 요청하는 경우를 모두 제한한다. */
    @Override
    public boolean tryNotificationEmail(UUID accountId, EmailAddress email, Instant now) {
        return reserve(List.of("notice:account:" + accountId, "notice:" + keyFor(email)), now, true);
    }

    /** 목적별로 독립된 키를 사용하고 동일한 제한 알고리즘을 적용한다. */
    private boolean reserve(List<String> keys, Instant now, boolean registered) {
        try {
            // 미가입 주소는 Redis 키를 만들지 않는다. Redis 장애 응답은 가입 여부와 무관하게 같다.
            Long result = redis.execute(RESERVE, keys, Long.toString(now.toEpochMilli()),
                    Long.toString(MIN_INTERVAL.toMillis()), Long.toString(WINDOW.toMillis()),
                    Integer.toString(MAX_RESENDS), registered ? "1" : "0");
            if (result == null) {
                throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
            }
            return result == 1L;
        } catch (DataAccessException exception) {
            // 제한을 검사할 수 없을 때 메일을 무제한으로 발급하지 않는다.
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 정규화한 로그인 이메일의 해시를 써서 Redis 키에 주소 원문이 남지 않게 한다. */
    private static String keyFor(EmailAddress email) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(email.value().getBytes(StandardCharsets.UTF_8));
            return "account:email-verification:resend:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 쓸 수 없다", exception);
        }
    }
}
