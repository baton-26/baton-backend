# 이메일 가입과 로그인 API

[API 목차](convention/api-convention.md) · [소셜 로그인](social-login-api.md) · [강사 연락처](interview-api.md) · [회원 탈퇴](safety-api.md#회원-탈퇴)

가입 → 이메일 인증 → 로그인 순서로 진행한다. 가입과 인증 완료는 로그인 상태를 만들지 않는다. 학원 검수는 원장이 로그인한 뒤 [학원 API](academy-api.md)에서 별도로 신청한다.

## 가입과 이메일 인증

| 요청 | JSON 본문 | 성공 |
| --- | --- | --- |
| `POST /api/v1/accounts` | 아래 가입 예시 | `201`과 새 회원의 `id` |
| `POST /api/v1/email-verifications/confirm` | `challengeId`(UUID), `token`(문자열) | `204` |
| `POST /api/v1/email-verifications/resend` | `email` | `204` |

```json
{
  "email": "owner@example.com",
  "password": "<가입자가 입력한 비밀번호>",
  "role": "OWNER",
  "agreedTerms": [
    {"type": "SERVICE_TERMS", "version": "0.1"},
    {"type": "PRIVACY_POLICY", "version": "0.1"}
  ]
}
```

- 공개 가입 역할은 `OWNER`와 `INSTRUCTOR`다. 비밀번호는 8자 이상(UTF-16 단위), UTF-8 기준 72바이트 이하다. 예시의 꺾쇠 부분은 실제 입력으로 바꾼다.
- 두 필수 약관과 선택 약관 `MARKETING_EMAIL`의 현재 버전은 모두 `0.1`이다. 동의한 항목만 한 번씩 보낸다.
- 입력 오류는 `400 REQUEST_INVALID`, 가입 중단은 `403 ACCOUNT_SIGNUP_DISABLED`, 중복 이메일은 `409 ACCOUNT_EMAIL_ALREADY_REGISTERED`다.
- [인증 링크](sequence/01-auth/02-email-verification.md)는 24시간 유효하다. 재발송해도 이전 링크는 자체 만료 전까지 쓸 수 있다. 한 번 인증에 성공하면 다른 인증 링크도 쓸 수 없다. 사용할 수 없는 링크는 `400 ACCOUNT_EMAIL_VERIFICATION_INVALID`다.
- 형식이 올바른 재발송 요청은 미가입, 이미 인증됨, 횟수 초과를 구분하지 않는다. `204`는 메일 도착을 보장하지 않는다.

## 웹과 앱의 로그인 유지

웹은 먼저 `GET /api/v1/auth/csrf`로 쿠키와 응답을 받는다. 응답의 `header`를 헤더 이름으로, `token`을 값으로 사용한다. 웹 로그인은 첫 요청부터 이 헤더와 쿠키가 필요하다. 인증 쿠키가 있는 브라우저의 변경 요청도 같은 방식으로 보낸다.

| 기능 | 웹 | 앱 |
| --- | --- | --- |
| 로그인 | `POST /api/v1/auth/login` | `POST /api/v1/app/auth/login` |
| 재발급 | `POST /api/v1/auth/refresh` | `POST /api/v1/app/auth/refresh` |
| 로그아웃 | `POST /api/v1/auth/logout` | `POST /api/v1/app/auth/logout` |

1. 로그인은 JSON에 `email`, `password`를 보낸다. 웹에서만 `rememberMe`를 선택한다. 생략하거나 `false`면 브라우저 세션 쿠키를 사용한다.
2. 재발급은 웹에서 본문 없이 `__Host-baton-refresh` 쿠키를, 앱에서 JSON의 `refreshToken`을 사용한다. 성공할 때마다 두 토큰이 바뀐다. 기기마다 한 번에 하나만 요청한다.
3. 로그아웃은 웹의 `__Host-baton-access` 쿠키 또는 앱의 `Authorization: Bearer <accessToken>` 헤더로 현재 기기를 지정한다. 본문은 없다. 성공하면 `204`이며 웹은 두 쿠키를 지우고 앱은 보관한 토큰을 폐기한다.

**웹 로그인·재발급 성공**과 로그인한 회원의 `GET /api/v1/auth/me` 응답은 `200`과 아래 본문이다. 웹 로그인·재발급은 두 토큰을 `Secure`, `HttpOnly`, `SameSite=Lax`, `Path=/` 쿠키로 보낸다.

```json
{"id": "00000000-0000-4000-8000-000000000001", "role": "OWNER"}
```

**앱 로그인·재발급 성공**은 `200`과 아래 본문이다. 앱은 이후 보호된 API에 Bearer 헤더를 보낸다.

```json
{
  "user": {"id": "00000000-0000-4000-8000-000000000001", "role": "OWNER"},
  "accessToken": "<접근 토큰>",
  "refreshToken": "<재발급 토큰>"
}
```

접근 토큰은 10분간 유효하다. [기기별 로그인 기록](sequence/01-auth/05b-token-refresh.md)의 미사용 만료와 최초 로그인부터의 최대 기간은 웹 기본 1일·1일, 웹 로그인 유지 14일·30일, 앱 30일·90일이다.

| 응답 | 화면 처리 |
| --- | --- |
| `401 AUTH_INVALID_CREDENTIALS` | 탈퇴·미가입·비밀번호 오류 모두 “이메일 또는 비밀번호를 확인해 주세요.”로 안내한다. |
| `403 AUTH_EMAIL_UNVERIFIED` | 이메일 인증과 재발송을 안내한다. |
| `429 AUTH_LOGIN_LIMITED` | 연속 5회 실패 시 15분간 로그인을 제한한다. |
| `401 AUTH_ACCESS_EXPIRED` | 재발급에 성공하면 원래 요청을 한 번 다시 시도한다. |
| `401 AUTH_LOGIN_REQUIRED` | 재발급을 반복하지 않고 로그인 화면으로 이동한다. |
| `403 ACCOUNT_SUSPENDED` | 정지 안내를 표시한다. |
| `503 SERVICE_UNAVAILABLE` | 일시 장애를 안내하고 잠시 후 다시 시도한다. |

## 비밀번호 재설정

| 요청 | JSON 본문 | 성공 |
| --- | --- | --- |
| `POST /api/v1/password-resets` | `email` | `202` |
| `POST /api/v1/password-resets/confirm` | `challengeId`(UUID), `token`, 새 `password` | `204` |

- 올바른 형식의 요청에는 가입 여부와 발송 제한 여부에 관계없이 같은 접수 안내를 표시한다. 인증 메일 재발송과 재설정은 이메일별로 각각 1분에 1회, 최근 24시간에 최대 5회다.
- [메일 링크](convention/api-convention.md#3-로그인-정보)의 조각에서 필요한 값을 읽고 주소 표시줄에서 지운다. 사용자가 확인한 뒤에만 완료 요청을 보낸다. 재설정 링크는 30분 유효하다.
- 새 비밀번호도 가입과 같은 규칙을 따른다. 잘못된 입력은 `400 REQUEST_INVALID`, 만료·재사용 등 쓸 수 없는 링크는 `400 AUTH_RESET_INVALID`다.
- [재설정 성공](sequence/01-auth/08-password-reset-confirm.md) 시 같은 로그인 수단의 다른 재설정 링크와 모든 기기의 이전 로그인이 무효가 된다. 새 비밀번호로 다시 로그인한다.
