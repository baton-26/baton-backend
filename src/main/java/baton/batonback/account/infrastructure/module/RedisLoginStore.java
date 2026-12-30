package baton.batonback.account.infrastructure.module;

import baton.batonback.account.application.command.TokenSecrets;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.shared.BusinessException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** 로그인 한 건을 Redis 해시 한 개에 저장하고 서로 영향이 없는 기기별 키로 만료시킨다. */
@Component
@RequiredArgsConstructor
class RedisLoginStore implements LoginStore {

    // 이전 릴리즈에서 발급한 기기도 포함한다. 한 번에 전체 키 공간을 잠그지 않는다.
    private static final DefaultRedisScript<String> REMOVE_DEVICES = new DefaultRedisScript<>("""
            local page = redis.call('SCAN', ARGV[1], 'MATCH', ARGV[2], 'COUNT', 100)
            for _,key in ipairs(page[2]) do
                if redis.call('HGET',key,'id') == ARGV[3] then redis.call('DEL',key) end
            end
            return page[1]
            """, String.class);
    private static final String LOGIN = "baton:login:";
    private static final String FAILURE = "baton:fail:";
    private static final DefaultRedisScript<Long> COUNT_FAILURE = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count <= 5 then redis.call('EXPIRE', KEYS[1], 900) end
            return count
            """, Long.class);
    private static final DefaultRedisScript<Long> CREATE = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[1]) == 1 then return 0 end
            redis.call('HSET', KEYS[1], 'id', ARGV[1], 'version', ARGV[2],
                'mode', ARGV[3], 'deadline', ARGV[4], 'digest', ARGV[5])
            redis.call('EXPIRE', KEYS[1], ARGV[6])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    // Redis의 단일 시계를 기준으로 중복 요청과 뒤늦은 재사용을 구분한다.
    private static final DefaultRedisScript<Long> ROTATE = new DefaultRedisScript<>("""
            local record = redis.call('HMGET', KEYS[1], 'digest', 'previous', 'rotated', 'deadline')
            if not record[1] then return 0 end
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
            local ttl = math.min(tonumber(ARGV[3]) * 1000, tonumber(record[4]) * 1000 - now)
            if ttl <= 0 then return 0 end
            if record[1] == ARGV[1] then
                redis.call('HSET', KEYS[1], 'digest', ARGV[2], 'previous', ARGV[1], 'rotated', now)
                redis.call('PEXPIRE', KEYS[1], ttl)
                return 1
            end
            if record[2] == ARGV[1] and now - tonumber(record[3]) > 10000 then
                redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    /** {@inheritDoc} */
    @Override
    public boolean rotate(UUID sid, String current, String next, long seconds) {
        return Long.valueOf(1).equals(redis.execute(ROTATE, List.of(LOGIN + sid),
                current, next, String.valueOf(seconds)));
    }

    /** {@inheritDoc} */
    @Override
    public void end(UUID sid) {
        redis.delete(LOGIN + sid);
    }

    /** 커밋 이후에는 해당 회원에게 새 기기를 발급할 수 없다. 기존 기기의 소유자를 확인하고 지운다. */
    @Override
    public void endAll(UUID member) {
        String cursor = "0";
        do {
            cursor = redis.execute(REMOVE_DEVICES, List.of(), cursor, LOGIN + "*", member.toString());
        } while (cursor != null && !"0".equals(cursor));
    }

    /** {@inheritDoc} */
    @Override
    public void checkUnlocked(String email) {
        String count = redis.opsForValue().get(FAILURE + TokenSecrets.digest(email));
        if (count != null && Integer.parseInt(count) >= 5) {
            throw new BusinessException(AccountErrorCode.AUTH_LOGIN_LIMITED);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void fail(String email) {
        redis.execute(COUNT_FAILURE, List.of(FAILURE + TokenSecrets.digest(email)));
    }

    /** {@inheritDoc} */
    @Override
    public void clearFailures(String email) {
        redis.delete(FAILURE + TokenSecrets.digest(email));
    }

    /** 저장과 만료 설정 사이에 장애가 생겨 영구 레코드가 남지 않게 한다. */
    @Override
    public void start(UUID sid, Device device, String digest) {
        Long result = redis.execute(CREATE, List.of(LOGIN + sid), device.accountId().toString(),
                String.valueOf(device.version()), device.mode().name(), String.valueOf(device.deadline()),
                digest, String.valueOf(TimeUnit.DAYS.toSeconds(device.mode().idleDays)));
        if (!Long.valueOf(1).equals(result)) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** {@inheritDoc} */
    @Override
    public Device find(UUID sid) {
        Map<Object, Object> values = redis.opsForHash().entries(LOGIN + sid);
        if (values.isEmpty()) {
            return null;
        }
        return new Device(UUID.fromString((String) values.get("id")), Integer.parseInt((String) values.get("version")),
                Mode.valueOf((String) values.get("mode")), Long.parseLong((String) values.get("deadline")));
    }
}
