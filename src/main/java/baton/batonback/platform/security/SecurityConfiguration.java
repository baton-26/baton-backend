package baton.batonback.platform.security;

import baton.batonback.platform.AccessVerifier;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.util.WebUtils;

import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 모든 요청에 적용하는 보안 기본 설정이다.
 *
 * <p>기본은 모두 차단이다. 로그인 없이 쓸 수 있는 주소는 여기에 하나씩 적어야 열린다.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

    /** 컨테이너의 상태 검사가 호출하는 주소다. Nginx가 외부 요청을 막으므로 서버 안에서만 닿는다. */
    private static final String HEALTH_PATH = "/actuator/health";

    // 게시판만 비회원 접근과 선택적 로그인을 함께 지원한다. 관리용 공고 주소와 구분한다.
    private static final Pattern BOARD = Pattern.compile("/api/v1/public-jobs(?:/[0-9]+)?");

    /** 이메일 가입 주소다. 가입은 로그인하기 전에 쓰는 기능이라 POST만 로그인 없이 연다. */
    private static final String SIGN_UP_PATH = "/api/v1/accounts";

    /** 이메일 인증은 로그인 전에 진행한다. 두 경로의 POST 외에는 공개하지 않는다. */
    private static final String CONFIRM_EMAIL_PATH = "/api/v1/email-verifications/confirm";
    private static final String RESEND_EMAIL_PATH = "/api/v1/email-verifications/resend";

    // 소셜 가입과 제공자별 시작·복귀 경로만 허용한다. 나중에 추가될 다른 API를 일괄 공개하지 않는다.
    private static final Set<String> SOCIAL_POSTS = Set.of(
            "/api/v1/accounts/social",
            "/api/v1/auth/social/google/start", "/api/v1/auth/social/kakao/start", "/api/v1/auth/social/naver/start");
    private static final Set<String> SOCIAL_CALLBACKS = Set.of(
            "/api/v1/auth/social/google/callback", "/api/v1/auth/social/kakao/callback",
            "/api/v1/auth/social/naver/callback");

    private static final Set<String> PUBLIC_POSTS = Set.of(SIGN_UP_PATH, CONFIRM_EMAIL_PATH, RESEND_EMAIL_PATH,
            "/api/v1/auth/login", "/api/v1/app/auth/login",
            "/api/v1/auth/refresh", "/api/v1/app/auth/refresh",
            "/api/v1/auth/logout", "/api/v1/app/auth/logout",
            "/api/v1/password-resets", "/api/v1/password-resets/confirm");

    /** 토큰 검사를 건너뛸 경로다. 로그인 여부로 표시 범위가 달라지는 게시판은 제외한다. */
    static boolean isPublic(HttpServletRequest request) {
        String path = request.getRequestURI();
        return switch (request.getMethod()) {
            case "GET" -> HEALTH_PATH.equals(path) || "/api/v1/auth/csrf".equals(path)
                    || SOCIAL_CALLBACKS.contains(path);
            case "POST" -> PUBLIC_POSTS.contains(path) || SOCIAL_POSTS.contains(path);
            default -> false;
        };
    }

    /** 인증 정보가 있다면 AccessFilter가 먼저 검증한 뒤 게시판 읽기만 허용한다. */
    private static boolean isBoardRead(HttpServletRequest request) {
        return "GET".equals(request.getMethod()) && BOARD.matcher(request.getRequestURI()).matches();
    }

    /** 로그인 자체와 브라우저의 자동 인증 정보가 쓰이는 모든 변경 요청을 보호한다. */
    static boolean needsCsrf(HttpServletRequest request) {
        return !Set.of("GET", "HEAD", "OPTIONS", "TRACE").contains(request.getMethod())
                && ("/api/v1/auth/login".equals(request.getRequestURI())
                || SOCIAL_POSTS.contains(request.getRequestURI())
                || WebUtils.getCookie(request, "__Host-baton-access") != null
                || WebUtils.getCookie(request, "__Host-baton-refresh") != null);
    }

    /**
     * 요청을 검사하는 필터 묶음을 만든다.
     *
     * @param verifier 실제 기기와 회원을 검사하는 구현
     * @param http Spring Security가 제공하는 설정 도구
     * @param errorResponder 401과 403을 공통 오류 형식으로 답하는 처리기
     * @return 모든 요청에 적용하는 필터 묶음
     * @throws Exception 설정을 만들지 못한 경우
     */
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityErrorResponder errorResponder,
            AccessVerifier verifier)
            throws Exception {
        var csrfTokens = new CookieCsrfTokenRepository();
        csrfTokens.setCookieName("__Host-baton-csrf");
        csrfTokens.setCookieCustomizer(cookie -> cookie.secure(true).path("/").sameSite("Lax"));
        http
                // 로그인 상태를 서버 세션에 두지 않는다. 요청마다 토큰으로 확인한다.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens)
                        .requireCsrfProtectionMatcher(SecurityConfiguration::needsCsrf))
                .addFilterBefore(new AccessFilter(verifier, errorResponder), AnonymousAuthenticationFilter.class)
                // 로그아웃은 로그인 기능과 함께 API로 만든다. 기본 로그아웃 주소는 두지 않는다.
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(requests -> requests
                        // 서버가 오류 주소로 다시 넘긴 요청이다. 막으면 원래의 오류가 401로 바뀐다.
                        // 밖에서 오류 주소를 직접 호출하는 요청은 여기에 해당하지 않아 아래 규칙으로 막힌다.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(SecurityConfiguration::isPublic).permitAll()
                        .requestMatchers(SecurityConfiguration::isBoardRead).permitAll()
                        .requestMatchers("/actuator/**").denyAll()
                        .anyRequest().authenticated())
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(errorResponder)
                        .accessDeniedHandler(errorResponder));
        return http.build();
    }

    /**
     * 비밀번호를 해시로 바꾸고 대조하는 도구를 만든다.
     *
     * <p>새 해시는 bcrypt로 만들고 앞에 방식 표시({@code {bcrypt}})를 붙인다. 표시가 있어 나중에
     * 방식을 바꿔도 예전 해시를 그대로 대조할 수 있다. bcrypt는 앞 72바이트까지만 쓰므로
     * 비밀번호 길이 규칙이 그보다 긴 값을 미리 막는다.
     *
     * @return 방식 표시를 붙이는 비밀번호 인코더
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
