package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.port.SocialFlowStore;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.shared.BusinessException;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Redis 메모리에 최소 검증 정보만 저장하며 발급한 임시 쿠키 원문은 키에 넣지 않는다. */
@Component
@RequiredArgsConstructor
class RedisSocialFlowStore implements SocialFlowStore {

    private static final String REQUEST = "baton:social:request:";
    private static final String PENDING = "baton:social:signup:";
    private static final String WITHDRAWAL = "baton:social:withdraw:";
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    /** {@inheritDoc} */
    @Override
    public void begin(String key, Request request) {
        save(REQUEST + key, request, LIFETIME);
    }

    /** {@inheritDoc} */
    @Override
    public Request consumeRequest(String key) {
        return take(REQUEST + key, Request.class);
    }

    /** {@inheritDoc} */
    @Override
    public void prepare(String key, Pending pending) {
        save(PENDING + key, pending, LIFETIME);
    }

    /** {@inheritDoc} */
    @Override
    public Pending consumePending(String key) {
        return take(PENDING + key, Pending.class);
    }

    /** {@inheritDoc} */
    @Override
    public void prepareWithdrawal(String key, Withdrawal withdrawal) {
        save(WITHDRAWAL + key, withdrawal, WITHDRAWAL_LIFETIME);
    }

    /** {@inheritDoc} */
    @Override
    public Withdrawal consumeWithdrawal(String key) {
        return take(WITHDRAWAL + key, Withdrawal.class);
    }

    /** 값과 유효기간을 함께 기록하고 기존 값을 덮어쓰지 않는다. */
    private void save(String key, Object value, Duration lifetime) {
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, json.writeValueAsString(value), lifetime))) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** GETDEL로 조회와 삭제를 한 번에 처리한다. Redis 접속 실패는 호출자가 503으로 구분한다. */
    private <T> T take(String key, Class<T> type) {
        String value = redis.opsForValue().getAndDelete(key);
        if (value != null) {
            try {
                T result = json.readValue(value, type);
                if (result != null) return result;
            } catch (JacksonException malformed) {
                // 이전 형식의 임시 값이나 잘못된 값의 원문을 로그에 노출하지 않는다.
                throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
            }
        }
        throw new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID);
    }
}
