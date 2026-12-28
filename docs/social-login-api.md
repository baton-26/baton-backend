# 웹 소셜 로그인 API

[API 공통 규칙](convention/api-convention.md) · [로그인 순서](sequence/01-auth/04-social-login.md) · [가입 순서](sequence/01-auth/04b-social-signup.md)

웹에서는 `google`, `kakao`, `naver`를 각각 켤 수 있다. 기본값은 모두 꺼짐이다. 신규 가입 허용 여부는 로그인 제공자와 별도로 관리한다. 모바일 소셜 로그인은 후속 작업이다.

## 구글 로그인 설정과 검증

1. Google Cloud 웹 클라이언트의 승인된 리디렉션 URI를 `https://www.baton26.kr/api/v1/auth/social/google/callback`으로 등록한다. 시작 요청도 같은 HTTPS 사이트에서 보낸다. 브라우저가 정한 복귀 주소는 받지 않는다.
2. 서버에 `BATON_GOOGLE_CLIENT_ID`와 `BATON_GOOGLE_CLIENT_SECRET`을 주입한 뒤 `BATON_GOOGLE_ENABLED=true`로 켠다. 켠 상태에서 필수값이 비면 서버 기동을 중단한다. 꺼진 상태에서는 시작과 콜백 모두 `404 AUTH_SOCIAL_UNAVAILABLE`이다. [운영 적용 절차](../infra/scripts/README.md#구글-로그인-운영)는 신규 가입 허용 설정과 분리한다.
3. 구글에는 `openid email`만 요청한다. 서버에서 인가 코드를 교환하고 PKCE S256, ID 토큰의 서명·발급자·대상·유효시간·nonce를 확인한다. [구글 OpenID Connect 명세](https://developers.google.com/identity/openid-connect/openid-connect)에 따라 `GOOGLE`과 `sub`로 회원을 찾는다. 이름과 사진은 요청하지 않는다.
4. 가입 시 이메일 주소와 `email_verified=true`를 함께 받은 경우에만 알림용 주소를 인증 처리한다. 주소가 없어도 가입할 수 있다. 같은 이메일의 기존 회원을 연결하거나, 재로그인 중에 기존 알림 주소를 바꾸지 않는다.

**로컬 검증** · `./gradlew test --tests '*GoogleLogin*'`으로 구글 응답만 모의하고 PostgreSQL과 Redis는 테스트 컨테이너에서 실행한다. 실제 키가 필요 없다. 로컬에서 서버가 키를 읽어 시작 요청에 성공해도 등록된 콜백은 운영 사이트로 향하므로 로컬 쿠키로는 인증이 끝나지 않는다.

**실제 계정 검증** · 승인된 시험 계정으로 아래 시작·콜백 절차를 따른다. 신규 가입이 열린 경우 역할과 약관을 제출한 뒤 로그아웃한다. 같은 구글 계정으로 다시 로그인하고 `GET /api/v1/auth/me`에서 같은 회원인지 확인한다. 가입이 닫혔다면 신규 회원은 `403 ACCOUNT_SIGNUP_DISABLED`, 기존 회원은 정상 로그인해야 한다. 인가 주소나 코드, 키, 쿠키와 토큰은 기록하지 않는다.

## 카카오 로그인 설정과 검증

1. [카카오 로그인 설정](https://developers.kakao.com/docs/ko/kakaologin/prerequisite)에서 카카오 로그인과 OpenID Connect를 켠다. REST API 키에 `https://www.baton26.kr/api/v1/auth/social/kakao/callback`을 리다이렉트 URI로 등록한다. 이메일을 받을 때는 카카오계정 이메일(`account_email`)을 선택 동의로 설정한다.
2. 백엔드에 `BATON_KAKAO_CLIENT_ID`(REST API 키)와 `BATON_KAKAO_CLIENT_SECRET`(카카오 로그인용 클라이언트 시크릿)을 주입하고 `BATON_KAKAO_ENABLED=true`로 켠다. 켠 상태에서 한 값이라도 비면 기동을 중단한다. 꺼져 있으면 시작·콜백 모두 `404 AUTH_SOCIAL_UNAVAILABLE`이다. [운영 적용 절차](../infra/scripts/README.md#카카오-로그인-운영)를 따른다.
3. 웹은 `POST /api/v1/auth/social/kakao/start`가 반환한 인가 주소로 이동한다. 서버는 `openid`만 요청하고 PKCE S256과 일회용 `state`를 사용한다. 코드 교환 시 클라이언트 시크릿을 POST 본문에 전달한다. ID 토큰의 서명·발급자·대상·유효 시간·nonce를 검증한 뒤 `KAKAO`와 `sub`로 회원을 찾는다.
4. 토큰 응답에 `account_email` 권한이 있거나 ID 토큰에 이메일이 있으면 [카카오 사용자 정보 API](https://developers.kakao.com/docs/ko/kakaologin/rest-api)에서 인증 여부를 확인한다. ID 토큰과 사용자 정보의 `sub`가 다르면 인증을 거절한다. 가입 시 같은 사용자 정보 응답에 이메일과 `email_verified=true`가 함께 있을 때만 알림 주소를 저장한다. 이메일 미제공·미인증 상태로도 가입할 수 있다. 다른 제공자의 계정과 통합하거나 재로그인 때 주소를 덮어쓰지 않는다.

**로컬 검증** · `./gradlew test --tests '*KakaoLogin*'`으로 모의 카카오 서버와 실제 PostgreSQL·Redis 테스트 컨테이너를 사용한다. 외부 키가 필요 없다. 로컬 시작 요청만으로 운영 도메인의 콜백을 검증할 수는 없다.

**실제 계정 검증** · 웹 연동 후 같은 HTTPS 사이트에서 승인된 시험 계정으로 취소, 이메일 선택 동의 생략, 역할·약관 제출, 로그아웃과 재로그인을 확인한다. `GET /api/v1/auth/me`의 회원 번호가 이전과 같아야 한다. 가입이 닫혀 있을 때는 미가입자에게만 `403 ACCOUNT_SIGNUP_DISABLED`가 돌아오는지 확인한다. 키와 인가 주소, 코드, 토큰, 쿠키는 기록하지 않는다.

## 네이버 로그인 설정과 검증

1. [네이버 로그인 개발 가이드](https://developers.naver.com/docs/login/devguide/devguide.md)에 따라 웹 앱을 등록하고 복귀 주소를 `https://www.baton26.kr/api/v1/auth/social/naver/callback`으로 고정한다. [네이버 OIDC 설정](https://nid.naver.com/.well-known/openid-configuration)을 사용한다.
2. 백엔드에 `BATON_NAVER_CLIENT_ID`와 `BATON_NAVER_CLIENT_SECRET`을 주입하고 `BATON_NAVER_ENABLED=true`로 켠다. 켠 상태에서 하나라도 비면 기동이 중단된다. 꺼져 있을 때 시작·콜백은 `404 AUTH_SOCIAL_UNAVAILABLE`이다. [운영 절차](../infra/scripts/README.md#네이버-로그인-운영)를 따른다.
3. `POST /api/v1/auth/social/naver/start`가 반환한 주소로 이동한다. 권한은 `openid`만 요청한다. 서버는 PKCE S256과 일회용 state를 적용하고 클라이언트 인증 정보를 코드 교환 POST 본문으로만 전송한다. ID 토큰의 서명·발급자·대상·유효 시간·nonce를 검증하고 `NAVER`와 `sub`로 회원을 식별한다. 프로필과 이메일은 가져오지 않는다.

**로컬 검증** · `./gradlew test --tests '*NaverLogin*'`으로 외부 키 없이 모의 네이버 서버와 PostgreSQL·Redis에서 확인한다.

**실제 계정 검증** · 웹 연동 후 승인한 시험 계정으로 취소, 이메일 없는 가입, 로그아웃, 재로그인 후 동일한 회원 번호를 확인한다. 가입 중지 시 기존 회원만 로그인할 수 있어야 한다. 인가 주소·키·코드·토큰·쿠키는 기록하지 않는다.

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

## 3. 소셜 신규 가입 완료

콜백을 받은 브라우저에서 `POST /api/v1/accounts/social`로 역할과 약관을 보낸다. 가입 전용 쿠키와 CSRF 쿠키를 함께 전송하고 `GET /api/v1/auth/csrf`가 반환한 `header` 이름으로 `token` 값을 보낸다.

```json
{
  "role": "OWNER",
  "agreedTerms": [
    {"type": "SERVICE_TERMS", "version": "0.1"},
    {"type": "PRIVACY_POLICY", "version": "0.1"}
  ]
}
```

- `OWNER`와 `INSTRUCTOR` 중 하나를 선택한다. 필수 약관 두 건에 동의해야 한다. 선택한 경우에만 `MARKETING_EMAIL`을 추가한다. 중복 항목과 이전 버전은 거절한다.
- 제공자, 회원 식별자, 이메일, 인증 여부는 서버가 콜백에서 확인한 값만 사용한다. 이메일이 같아도 다른 로그인 수단의 계정과 합치지 않는다. 알림은 주소가 확인된 경우에만 받을 수 있다.
- 서버는 가입 허용 여부와 입력을 검사한 다음 Redis에서 임시 정보를 한 번만 꺼낸다. 역할이나 약관만 잘못 입력했다면 기한 안에 고쳐 보낼 수 있다.
- 성공하면 `201 Created`와 현재 회원을 돌려준다. 임시 쿠키는 만료시키고 `__Host-baton-access`와 `__Host-baton-refresh`를 설정한다. 로그인 유지 여부는 시작할 때 선택한 값을 따른다.

```json
{"id": "7b3c3a08-44fb-4cf1-bbb7-3acbdec84106", "role": "OWNER"}
```

회원·로그인 수단·약관 저장이 실패하면 모두 취소한다. 저장이 끝난 뒤 로그인 기록 생성만 실패하면 회원은 남고 인증 쿠키는 발급하지 않는다. 두 경우 모두 같은 제공자로 인증을 다시 시작한다. 이미 가입된 회원은 로그인 단계에서 찾는다.

## 오류 처리

실패 시 API 공통 Problem Details로 응답한다. 제공자의 원문, 인증 코드와 세부 검증 사유는 공개하지 않는다.

| 상태 | 코드 | 처리 |
| --- | --- | --- |
| 400 | `REQUEST_INVALID` | 역할과 약관 등 입력값을 수정한다. |
| 400 | `AUTH_SOCIAL_INVALID` | 요청 불일치, 사용·만료된 임시 정보, 제공자 검증 실패. 인증부터 다시 시작한다. |
| 400 | `AUTH_SOCIAL_CANCELLED` | 사용자가 취소한 요청을 종료한다. |
| 401 / 403 | `AUTH_LOGIN_REQUIRED` / `ACCOUNT_SUSPENDED` | 탈퇴 등 사용 불가 또는 정지 상태다. 신규 가입을 시도하지 않는다. |
| 403 | `ACCOUNT_SIGNUP_DISABLED` | 가입을 닫아도 기존 회원은 로그인할 수 있다. |
| 404 | `AUTH_SOCIAL_UNAVAILABLE` | 등록하지 않은 로그인 방식이다. |
| 409 | `ACCOUNT_SOCIAL_ALREADY_REGISTERED` | 별도 가입 요청으로 같은 제공자 계정이 이미 등록됐다. 소셜 로그인을 다시 시작한다. |
| 503 | `SERVICE_UNAVAILABLE` | Redis 장애 등으로 처리를 완료하지 못했다. 토큰을 발급하지 않는다. 연결 복구 후 인증을 다시 시작한다. |
