# 이메일 알림 수신 설정 API

[API 공통 규칙](convention/api-convention.md) · [서비스 내 알림](sequence/08-notifications/01-in-app-notifications.md) · [이메일 발송](sequence/08-notifications/02-external-delivery.md)

로그인한 본인의 설정만 다룬다. 계정 ID는 인증 정보로 결정한다. 두 API 모두 같은 형태의 JSON을 반환한다.

| 요청 | 동작 |
| --- | --- |
| `GET /api/v1/accounts/me/notification-settings` | 현재 선택과 회원 버전을 조회한다. |
| `PUT /api/v1/accounts/me/notification-settings` | 조회한 버전과 세 선택을 모두 보내고, 저장 후 최신 상태를 받는다. |

## 사용 예시

가입 직후에는 세 항목 모두 켜져 있다. 아래는 현재 버전이 3인 사용자가 추천을 선택하고 면접 안내를 해제한 채 이메일 전체 수신을 끄는 요청이다.

```json
{
  "rowVersion": 3,
  "email": false,
  "recommendations": true,
  "interviews": false
}
```

변경 성공 시 200과 함께 저장된 상태를 반환한다. 다음 저장에는 응답의 `rowVersion`을 사용한다.

```json
{
  "rowVersion": 4,
  "email": false,
  "recommendations": true,
  "interviews": false
}
```

- `email`은 선택 이메일의 전체 수신 여부다. 이 값을 끌 때 화면에서 `recommendations`와 `interviews`를 강제로 끄지 않는다. 위 예시에서 `email`만 다시 켜면 새 추천 안내만 받는다.
- `recommendations`는 새 추천·재확인·응답 기한 안내에, `interviews`는 면접 일정·장소·조건 변경 및 취소 안내에 적용한다.
- 서비스 내 알림은 항상 표시한다. 알림함 필터나 읽음 처리에 이 설정을 쓰지 않는다.
- 필수 계정·인증 안내는 선택 수신을 모두 꺼도 유지한다. 알림 메일을 받기 위해서는 활성 계정과 인증된 이메일 주소가 필요하다. 회원가입 인증·비밀번호 재설정 링크는 별도의 인증 흐름을 따른다.
- 기존 알림, 읽음 시각, 발송 이력, 연락처 공개 동의를 변경하지 않는다. 이 API는 이메일을 직접 발송하지 않는다.

## 버전과 오류

- 현재 버전에서 값이 같으면 저장을 생략하고 버전을 유지한다. 다른 기기에서 회원 정보를 먼저 수정하면 409가 될 수 있다. 최신 설정과 버전을 다시 조회한 후 변경할 값을 확인한다.
- 버전은 0 이상의 정수, 세 항목은 JSON 불리언이다. 필드 누락, 잘못된 타입, 회원 ID나 임의 항목 추가는 허용하지 않는다.

| 응답 | 처리 |
| --- | --- |
| 400 `REQUEST_INVALID` | 필드와 JSON 타입을 확인한다. |
| 401 | 로그인 상태를 확인한다. |
| 403 | 웹에서 변경 시 접근 쿠키와 CSRF 헤더를 확인한다. |
| 409 `STATE_CONFLICT` | 먼저 저장된 설정을 확인하고 최신 버전으로 다시 요청한다. |
