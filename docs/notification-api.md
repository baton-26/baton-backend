# 회원 알림 API

[공통 API 규칙](convention/api-convention.md) · [알림함 흐름](sequence/08-notifications/01-in-app-notifications.md) · [이메일 발송 정책](sequence/08-notifications/02-external-delivery.md)

모든 요청은 로그인한 회원 본인에게만 적용한다. 회원 ID를 요청에 보내지 않는다. 웹에서 값을 바꿀 때는 접근 쿠키와 CSRF 헤더를 함께 보낸다. 앱은 Bearer 인증을 사용한다. 로그인 정보가 없거나 유효하지 않으면 401로 응답한다.

서비스 안 알림은 이메일 수신 여부와 관계없이 표시한다. 알림을 읽어도 이메일 발송 상태는 바뀌지 않는다.

## 내 알림함

`GET /api/v1/notifications?filter=UNREAD&size=10`

| 매개변수 | 의미 |
| --- | --- |
| `filter` | `ALL` 전체(기본값), `UNREAD` 안 읽음, `RECOMMENDATION` 추천, `INTERVIEW` 면접, `ACCOUNT` 계정 |
| `size` | 한 페이지 1~50건. 기본 10건 |
| `cursor` | 첫 요청에는 생략한다. 다음 요청에는 직전 응답의 `nextCursor`를 그대로 넣는다. 필터를 바꾸면 처음부터 조회한다 |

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
- 생성 시각이 최신인 순서로 조회하고 시각이 같으면 ID 오름차순으로 정렬한다. 앞 페이지의 알림을 읽어도 해당 알림의 위치를 기준으로 이어 읽는다.
- 마지막 페이지의 `nextCursor`는 `null`이다. 없거나 본인 소유가 아닌 커서는 빈 목록을 반환한다. 잘못된 필터, 크기, UUID 형식에는 400 `REQUEST_INVALID`로 응답한다.
- 알림의 제목과 요약은 고정 문구다. 상대방 이름, 학원명, 주소, 연락처, 내부 메모, 사건 키와 외부 발송 상태는 포함하지 않는다.

## 전체 미읽음 수

`GET /api/v1/notifications/unread-count`

```json
{ "unreadCount": 3 }
```

현재 탭이나 페이지 크기와 관계없이 본인이 아직 읽지 않은 알림을 모두 센다. 알림이 없으면 0이다.
