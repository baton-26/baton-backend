package baton.batonback.matching.infrastructure.module;

import baton.batonback.matching.application.port.CandidateHandles;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** 후보 조건을 캐시하지 않고 조회한 운영자와 공고에 한해 15분 동안 번호만 연결한다. */
@Component
@RequiredArgsConstructor
class RedisCandidateHandles implements CandidateHandles {

    private static final Duration LIFETIME = Duration.ofMinutes(15);
    private final StringRedisTemplate redis;

    /** 한 페이지의 모든 연결을 한 번에 전송하며 각 키에 만료를 함께 설정한다. */
    @Override
    public List<UUID> issue(UUID operator, UUID job, List<UUID> instructors) {
        if (instructors.isEmpty()) return List.of();
        var handles = instructors.stream().map(ignored -> UUID.randomUUID()).toList();
        try {
            redis.executePipelined((RedisCallback<Object>) connection -> {
                for (int i = 0; i < handles.size(); i++) {
                    var key = key(operator, job, handles.get(i)).getBytes(StandardCharsets.UTF_8);
                    var value = instructors.get(i).toString().getBytes(StandardCharsets.UTF_8);
                    connection.stringCommands().setEx(key, LIFETIME.toSeconds(), value);
                }
                return null;
            });
            return handles;
        } catch (DataAccessException unavailable) {
            throw new BusinessException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 발급받은 뒤에도 프로필과 공고의 최신 자격은 별도로 검사한다. */
    @Override
    public Optional<UUID> resolve(UUID operator, UUID job, UUID handle) {
        try {
            return Optional.ofNullable(redis.opsForValue().get(key(operator, job, handle))).map(UUID::fromString);
        } catch (DataAccessException | IllegalArgumentException unavailable) {
            throw new BusinessException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 다른 운영자나 공고에서 가져온 번호는 존재하지 않는 번호처럼 취급한다. */
    private String key(UUID operator, UUID job, UUID handle) {
        return "baton:matching:candidate:" + operator + ":" + job + ":" + handle;
    }
}
