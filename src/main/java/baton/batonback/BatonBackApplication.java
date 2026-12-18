package baton.batonback;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * 바톤 백엔드를 시작하는 클래스다. 이 패키지 바로 아래 패키지 하나가 모듈 하나다.
 *
 * <p>Spring Boot는 로그인 수단이 없으면 임시 계정을 만들고 그 비밀번호를 로그에 남긴다.
 * 바톤은 아이디·비밀번호를 서버 메모리에 두는 로그인을 쓰지 않으므로 그 자동 설정을 끈다.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class BatonBackApplication {

    /**
     * 애플리케이션을 시작한다.
     *
     * @param args 실행할 때 넘긴 인자
     */
    public static void main(String[] args) {
        SpringApplication.run(BatonBackApplication.class, args);
    }

}
