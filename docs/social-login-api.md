# 웹 소셜 로그인 API

[API 공통 규칙](convention/api-convention.md) · [로그인 순서](sequence/01-auth/04-social-login.md) · [가입 순서](sequence/01-auth/04b-social-signup.md)

이 문서는 백엔드 공통 계약이다. `google`, `kakao`, `naver` 중 서버에 실제로 등록한 제공자만 사용한다. 10-2에서는 운영 제공자가 등록되지 않는다. 모의 제공자는 테스트에서만 동작한다. 모바일 소셜 로그인과 제공자별 실서비스 검증은 후속 작업이다.

## 1. 로그인 시작

웹에서 `GET /api/v1/auth/csrf`로 받은 쿠키와 CSRF 헤더를 함께 보낸다. `POST /api/v1/auth/social/{provider}/start`의 본문은 `{"rememberMe":true}` 또는 `{}`다. 기본값은 로그인 유지 해제다. 임의의 복귀 주소나 회원 정보는 받지 않는다.

- 성공하면 `200`과 `{"authorizationUrl":"https://provider.example.invalid/authorize?…"}`를 받는다. 브라우저는 이 주소로 이동한다.
- `__Host-baton-social` 쿠키는 HttpOnly·Secure·SameSite=Lax·Path=/로 설정하고 10분 뒤 만료시킨다. 제공자, 브라우저 쿠키, 일회용 `state`가 일치해야 인증을 계속한다. 다시 시작하면 새 쿠키로 대체한다.
- 서버에서 검증값을 Redis에 잠시 보관한다. 제공자 설정에 따라 PKCE S256을 사용하고 OpenID Connect에서는 서명, 발급자, 대상과 `nonce`를 검증한다.

## 2. 제공자에서 돌아올 때

제공자는 등록된 `GET /api/v1/auth/social/{provider}/callback`에 `code`와 `state`를 돌려준다. 동의 취소 시에는 코드 대신 `error=access_denied`가 올 수 있다. 검증값을 한 번만 꺼내고 서버가 제공자와 직접 코드를 교환한다. 브라우저와 서버 모두 인가 코드, 이동 주소, 쿠키, 토큰을 로그에 남기지 않는다.

| 검증 결과 | 브라우저 응답 | 프론트 처리 |
| --- | --- | --- |
| 기존 회원 | `303` → `/auth#action=social-login` | `GET /api/v1/auth/me`로 현재 역할을 읽어 이동한다. |
| 신규 회원 | `303` → `/auth#action=social-signup` | 원장·강사 선택, 필수·선택 약관을 표시한다. 동일 이메일로 다른 수단을 쓰면 별도 계정이 만들어진다고 안내한다. |

- 화면의 주소 조각은 안내용이다. 화면에서 읽고 제거한다. URL에 바톤 토큰, 외부 토큰이나 가입용 비밀값을 붙이지 않는다.
- 기존 회원은 제공자와 고유 회원 번호로 찾는다. 이용 제한이 있으면 신규 가입으로 보내지 않는다. 기존 이메일 로그인과 같은 바톤 접근·재발급 쿠키를 설정하고 임시 쿠키를 만료시킨다.
- 신규 회원은 가입이 열렸을 때만 `__Host-baton-social`을 새 가입 전용 쿠키로 교체한다. 새로 발급한 시점부터 10분간 유효하다. 로그인 권한은 없다. 서버가 받아 둔 이메일이 없더라도 가입할 수 있다.

## 오류 처리

실패 시 API 공통 Problem Details로 응답한다. 제공자의 원문, 인증 코드와 세부 검증 사유는 공개하지 않는다.

| 상태 | 코드 | 처리 |
| --- | --- | --- |
| 400 | `AUTH_SOCIAL_INVALID` | 요청 불일치, 사용·만료된 임시 정보, 제공자 검증 실패. 인증부터 다시 시작한다. |
| 400 | `AUTH_SOCIAL_CANCELLED` | 사용자가 취소한 요청을 종료한다. |
| 401 / 403 | `AUTH_LOGIN_REQUIRED` / `ACCOUNT_SUSPENDED` | 탈퇴 등 사용 불가 또는 정지 상태다. 신규 가입을 시도하지 않는다. |
| 403 | `ACCOUNT_SIGNUP_DISABLED` | 가입을 닫아도 기존 회원은 로그인할 수 있다. |
| 404 | `AUTH_SOCIAL_UNAVAILABLE` | 등록하지 않은 로그인 방식이다. |
| 503 | `SERVICE_UNAVAILABLE` | Redis 장애 등으로 처리를 완료하지 못했다. 토큰을 발급하지 않는다. 연결 복구 후 인증을 다시 시작한다. |
