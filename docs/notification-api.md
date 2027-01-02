# 회원 알림 API

[공통 API 규칙](convention/api-convention.md) · [알림함 흐름](sequence/08-notifications/01-in-app-notifications.md) · [이메일 발송 정책](sequence/08-notifications/02-external-delivery.md)

모든 요청은 로그인한 회원 본인에게만 적용한다. 회원 ID를 요청에 보내지 않는다. 웹에서 값을 바꿀 때는 접근 쿠키와 CSRF 헤더를 함께 보낸다. 앱은 Bearer 인증을 사용한다. 로그인 정보가 없거나 유효하지 않으면 401로 응답한다.

서비스 안 알림은 이메일 수신 여부와 관계없이 표시한다. `OPERATOR_NOTICE`는 추천 탭에 고정된 요약만 표시한다. 내용은 별도로 조회하며 운영 안내는 이메일과 푸시로 발송하지 않는다. 내부 메모는 알림을 만들지 않는다. 알림을 읽어도 이메일 발송 상태는 바뀌지 않는다.

운영자 전용 [이메일 발송 실패 조회와 재발송](notification-email-admin-api.md)은 별도 API다.

## 내 알림함

`GET /api/v1/notifications?filter=UNREAD&size=10`

| 매개변수 | 의미 |
| --- | --- |
| `scope` | `ALL` 본인 알림함(기본값), `PRIVACY_CLEANUP` 본인의 개인정보 정리 실패 알림만(운영자 전용) |
| `filter` | `ALL` 전체(기본값), `UNREAD` 안 읽음, `RECOMMENDATION` 추천, `INTERVIEW` 면접, `ACCOUNT` 계정 |
| `size` | 한 페이지 1~50건. 기본 10건 |
| `cursor` | 첫 요청에는 생략한다. 다음 요청에는 직전 응답의 `nextCursor`를 그대로 넣는다. 범위나 필터를 바꾸면 처음부터 조회한다 |

```json
{
  "items": [
    {
      "id": "ec0552a2-d5bd-4b25-b220-475f3bddeb38",
      "kind": "NEW_MATCH",
      "category": "RECOMMENDATION",
      "title": "새 추천이 도착했어요",
      "summary": "추천 조건과 응답 기한을 확인해 주세요.",
      "createdAt": "2026-12-20T05:00:00Z",
      "readAt": null
    }
  ],
  "nextCursor": null
}
```

- `id`는 알림 번호다. `readAt`이 `null`이면 안 읽은 알림이다. 조회만으로 읽음 상태가 바뀌지 않는다.
- `category`로 탭을 구분하고 `kind`로 사건 종류를 구분한다. 모집 자동 중지는 추천, 면접 조율부터 채용 결과까지는 면접, 검수·신고 결과와 이용 안내는 계정 탭에 표시한다. 미등록 종류는 `ACCOUNT`의 `SERVICE_NOTICE`로 보여 준다.
- `PRIVACY_CLEANUP_FAILED`는 [개인정보 정리](privacy-retention.md) 실행이 실패했을 때 활성 운영자에게만 보낸다. `ACCOUNT` 탭에 표시하며 이메일 발송 내역을 만들지 않는다.
- 생성 시각이 최신인 순서로 조회하고 시각이 같으면 ID 오름차순으로 정렬한다. 앞 페이지의 알림을 읽어도 해당 알림의 위치를 기준으로 이어 읽는다.
- 마지막 페이지의 `nextCursor`는 `null`이다. 없거나 본인 소유가 아닌 커서는 빈 목록을 반환한다. 잘못된 필터, 크기, UUID 형식에는 400 `REQUEST_INVALID`로 응답한다.
- 알림의 제목과 요약은 고정 문구다. 상대방 이름, 학원명, 주소, 연락처, 내부 메모, 사건 키와 외부 발송 상태는 포함하지 않는다.

## 미읽음 수

`GET /api/v1/notifications/unread-count`

```json
{ "unreadCount": 3 }
```

현재 탭이나 페이지 크기와 관계없이 본인이 아직 읽지 않은 알림을 센다. 목록과 같은 `scope`를 받는다. 생략하면 기존처럼 전체 미읽음 수를 반환하고 알림이 없으면 0이다.

## 운영자 홈의 개인정보 정리 실패 알림

| 화면 동작 | 요청 |
| --- | --- |
| 실패 알림만 집계 | `GET /api/v1/notifications/unread-count?scope=PRIVACY_CLEANUP` |
| 안 읽은 실패 목록 | `GET /api/v1/notifications?scope=PRIVACY_CLEANUP&filter=UNREAD&size=10` |
| 읽은 항목을 포함한 이력 | `GET /api/v1/notifications?scope=PRIVACY_CLEANUP` |
| 선택한 한 건만 확인 | `POST /api/v1/notifications/{id}/read` |

```json
{
  "items": [
    {
      "id": "ef40f65e-9c67-428f-af09-ef9192f50b74",
      "kind": "PRIVACY_CLEANUP_FAILED",
      "category": "ACCOUNT",
      "title": "개인정보 정리에 실패했어요",
      "summary": "신고 자료 정리 중 오류가 발생했어요. 발생 시각의 서버 기록을 확인해 주세요.",
      "createdAt": "2027-01-01T18:00:01Z",
      "readAt": null
    }
  ],
  "nextCursor": null
}
```

- 현재 역할이 `OPERATOR`일 때만 이 범위를 요청할 수 있다. 목록과 건수 모두 비로그인은 401, 원장·강사는 403 `AUTH_FORBIDDEN`, 알 수 없는 범위는 400 `REQUEST_INVALID`다. 다른 운영자의 알림 번호로 읽으면 404다.
- 서버가 범위와 필터를 적용한 뒤 페이지를 나눈다. 일반 알림이 더 최신이어도 실패 알림을 찾을 수 있다. 현재 범위 밖의 커서는 빈 목록을 반환한다.
- 화면은 `kind`를 확인하고 서버가 준 `title`, `summary`, `createdAt`을 표시한다. 작업 종류를 알 수 없는 예전 알림에는 공통 문구가 표시된다. 회원 정보, 사건 키, 예외 원문은 보내지 않는다.
- 조회만으로 읽음 처리하지 않는다. 운영자가 확인한 건만 개별 읽음으로 처리하고 목록과 건수를 갱신한다. `destination`은 `null`이다. `read-all`은 다른 종류까지 읽음 처리하므로 이 화면에서는 사용하지 않는다.
- 읽음은 해당 운영자가 알림을 확인한 기록이다. 정리 재실행이나 장애 해결을 뜻하지 않는다. 미읽음 0건만으로 작업 성공을 판단할 수 없다.

## 알림 한 건 읽기

`POST /api/v1/notifications/{id}/read` · 본문 없음 · 성공 200

알림함 항목의 `id`를 사용한다. 다른 회원이 받은 알림과 없는 알림은 동일하게 404 `RESOURCE_NOT_FOUND`로 응답한다. 여러 번 호출해도 처음 읽은 시각을 반환한다.

```json
{
  "id": "ec0552a2-d5bd-4b25-b220-475f3bddeb38",
  "readAt": "2026-12-20T05:01:00Z",
  "destination": {
    "screen": "RECOMMENDATION",
    "resourceId": "b33bb27a-afa9-48f8-9459-bcc027db7111"
  }
}
```

웹과 앱은 `destination.screen`을 허용된 화면에 연결한다. `resourceId`는 이동할 자원의 ID다. 상세 대상이 필요한 알림에 ID가 없거나 종류를 해석할 수 없으면 `destination`이 `null`이다. 이때는 읽음 상태만 반영한다.

| 화면 코드 | 연결할 화면 | resourceId |
| --- | --- | --- |
| `RECOMMENDATION` | 현재 추천 상세·응답 | 매칭 ID |
| `INTERVIEW` | 면접 일정과 변경된 조건 확인 | 매칭 ID |
| `DISCLOSURE` | 일정 확정 후 공개 동의·장소 확인 | 매칭 ID |
| `HIRING_RESULT` | 채용 결과와 현재 확인 기한 | 매칭 ID |
| `JOB_MANAGEMENT` | 원장 공고 관리 | 구인 공고 ID |
| `JOB_NOTICES` | 원장이 받은 [공고 안내](operator-api.md#회원-안내-조회) | `jobRequestId`로 전달할 공고 ID |
| `MATCH_NOTICES` | 양측이 받은 [매칭 안내](operator-api.md#회원-안내-조회) | `caseId`로 전달할 매칭 ID |
| `ACADEMY_VERIFICATIONS` | 내 학원 검수 이력에서 해당 신청 찾기 | 검수 ID |
| `RECOMMENDATIONS`, `INTERVIEWS` | 추천 종료 또는 면접 취소·미진행 후 해당 목록 | `null` |
| `ACCOUNT_PROTECTION` | 신고자가 접수 번호를 입력하는 회원 보호 화면 | `null` |
| `ACCOUNT`, `PROFILE` | 내 계정, 프로필 | `null` |

과거 알림을 열어도 당시의 권한이 복원되지 않는다. 상세 정보는 해당 API에서 현재 권한과 상태를 다시 확인한 후 표시한다. 열람이 거절되면 이전에 저장한 개인정보를 보여 주지 않는다. 신고 결과는 기존 접수 번호로 확인하며 내부 신고 ID를 전달하지 않는다.

## 모두 읽기

`POST /api/v1/notifications/read-all` · 본문 없음 · 성공 204

선택한 필터나 페이지에 관계없이 갱신 시점에 본인에게 보이는 미읽음 알림 모두를 읽음 처리한다. 읽을 알림이 없어도 204다. 개별 읽기와 동시에 실행해도 이미 저장된 최초 읽음 시각을 유지한다. 두 POST 모두 웹에서 CSRF 검증에 실패하면 403으로 응답한다.
