package baton.batonback;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 개발 데이터와 격리된 PostgreSQL과 Redis를 Spring 테스트 컨텍스트와 함께 관리한다.
 *
 * <p>각 모듈 패키지의 테스트가 {@code @Import}로 가져다 쓸 수 있도록 공개 클래스로 둔다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class DataStoreTestConfiguration {

    /** 로컬과 같은 버전의 PostgreSQL에 JPA와 Flyway를 함께 연결한다. */
    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:18.7-trixie");
    }

    /** 임의의 호스트 포트에서 메모리 전용 Redis를 제공하고, 컨테이너 시작과 종료는 Spring에 맡긴다. */
    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redis() {
        GenericContainer<?> redis = new GenericContainer<>("redis:8.12.2-trixie");
        redis.addExposedPort(6379);
        redis.setCommand("redis-server", "--save", "", "--appendonly", "no");
        return redis;
    }
}
