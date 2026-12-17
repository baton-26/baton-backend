package baton.batonback;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** 전체 애플리케이션을 기동해 실제 데이터 저장소와의 연결을 검증한다. */
@SpringBootTest
@Import(DataStoreTestConfiguration.class)
class BatonBackApplicationTests {

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private StringRedisTemplate redis;

    /** Flyway가 준비한 시간표 제약용 확장이 JPA로도 조회되는지 확인한다. */
    @Test
    void flywayInstallsBtreeGist() {
        Object installed = entityManager.createNativeQuery(
                "SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'btree_gist')")
                .getSingleResult();

        assertThat(installed).isEqualTo(true);
    }

    /** Spring의 Redis 연결로 만료 기한이 있는 임시 값을 저장하고 다시 읽는다. */
    @Test
    void redisStoresTemporaryValues() {
        String key = "test:connection";
        redis.opsForValue().set(key, "ok", Duration.ofMinutes(1));

        assertThat(redis.opsForValue().get(key)).isEqualTo("ok");
        assertThat(redis.getExpire(key)).isPositive();
    }
}
