package baton.batonback.platform.security;

import baton.batonback.platform.AccessVerifier;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

/** 앱은 Bearer, 웹은 전용 쿠키만 사용한다. 로그인 전 경로에서는 오래된 토큰을 무시한다. */
@RequiredArgsConstructor
final class AccessFilter extends OncePerRequestFilter {

    private final AccessVerifier verifier;
    private final SecurityErrorResponder responder;

    /** 만료된 쿠키가 로그인과 재발급을 가로막지 않도록 공개 경로를 구분한다. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return SecurityConfiguration.isPublic(request);
    }

    /** DB 및 Redis 검사 실패 시에는 업무 코드에 진입하지 않는다. */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var cookie = WebUtils.getCookie(request, "__Host-baton-access");
        String header = request.getHeader("Authorization");
        if (cookie != null || header != null) {
            try {
                if (header != null && (cookie != null || !header.startsWith("Bearer "))) {
                    throw new BusinessException(CommonErrorCode.AUTH_LOGIN_REQUIRED);
                }
                CurrentUser user = verifier.verify(header == null ? cookie.getValue() : header.substring(7),
                        header != null);
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + user.role()))));
                SecurityContextHolder.setContext(context);
            } catch (BusinessException failure) {
                responder.respond(request, response, failure, failure.errorCode().status());
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
