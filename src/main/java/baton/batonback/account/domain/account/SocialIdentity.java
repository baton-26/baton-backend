package baton.batonback.account.domain.account;

import java.util.Objects;

/** 제공자가 검증한 회원 번호와 선택적인 알림 주소다. 메일 소유 확인은 별도 사실이다. */
public record SocialIdentity(AuthProvider provider, String subject, EmailAddress email, boolean emailVerified) {

    /** 제공자가 부여한 식별자는 이메일처럼 공백을 지우거나 소문자화하지 않는다. */
    public SocialIdentity {
        Objects.requireNonNull(provider);
        if (provider == AuthProvider.EMAIL || subject == null || subject.isBlank() || subject.indexOf(0) >= 0) {
            throw new IllegalArgumentException("유효한 소셜 로그인 수단이 필요합니다.");
        }
        if (email == null && emailVerified) {
            throw new IllegalArgumentException("주소 없이 이메일 인증을 기록할 수 없습니다.");
        }
    }

    /** 회원 번호와 주소를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "SocialIdentity[" + provider + "]";
    }
}
