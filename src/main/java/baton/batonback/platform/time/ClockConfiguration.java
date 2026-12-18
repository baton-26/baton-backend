package baton.batonback.platform.time;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 현재 시각을 주는 시계를 등록한다.
 *
 * <p>코드가 시각을 직접 읽지 않고 이 시계를 주입받아 쓰게 한다. 그래야 테스트에서 시각을 고정해
 * 만료 같은 시간 규칙을 확인할 수 있다.
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfiguration {

    /**
     * 서버의 현재 시각을 UTC 기준으로 주는 시계를 만든다.
     *
     * @return 시스템 시계
     */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
