# 운영자 알림 이메일 관리

[공통 규칙](convention/api-convention.md) · [발송 흐름](sequence/08-notifications/02-external-delivery.md) · [수신 설정](notification-settings-api.md)

두 API 모두 `OPERATOR`만 사용할 수 있다. 로그인 정보가 없으면 401, 원장·강사에게는 403을 반환한다. 웹에서 재발송을 요청할 때는 CSRF 헤더가 필요하다. 가입 인증과 비밀번호 재설정 메일은 대상에서 제외한다.

## 최종 실패 목록

`GET /api/v1/admin/email-deliveries/failures?size=10`

이메일 채널의 `FAILED`만 반환한다. 최초 등록 시각 내림차순, 같은 시각이면 발송 ID 오름차순이다. 재예약으로 실패 목록에서 빠진 행도 다음 페이지의 기준으로 사용할 수 있다. `size`는 1~50, 기본 10이다. 다음 페이지는 받은 `nextCursor`를 `cursor`에 넣는다.

```json
{
  "items": [
    {
      "id": "088b5afa-13e3-4ecb-ace2-0201cc98797e",
      "kind": "SLOT_SELECT_REQUEST",
      "errorCode": "RETRY_EXHAUSTED",
      "attemptCount": 4,
      "failedAt": "2026-12-26T18:42:00Z"
    }
  ],
  "nextCursor": null
}
```

`id`는 발송 건의 ID다. `failedAt`은 최종 실패를 기록한 UTC 시각이다. 수신자, 주소, 본문과 SMTP 응답 원문은 반환하지 않는다.

| 오류 코드 | 가능한 조치 |
| --- | --- |
| `RETRY_EXHAUSTED` | 일시 실패로 자동 재시도 한도를 소진했다. 원인을 확인한 뒤 한 번 더 예약할 수 있다. |
| `SMTP_REJECTED` | 영구 거부다. 발송 설정과 거부 원인을 확인한다. |
| `ACCEPTANCE_UNKNOWN` | 이미 접수됐을 수 있으므로 다시 보내지 않는다. |
| `UNCLASSIFIED` 등 | 알 수 없는 값이나 예상 밖의 상태 조합이다. 화면에는 재발송 버튼을 제공하지 않는다. |

## 한 번 더 보내기

`POST /api/v1/admin/email-deliveries/{id}/retry`

```json
{ "attemptCount": 4 }
```

목록에서 본 누적 시도 횟수를 그대로 보낸다. 발송 대상이나 내용을 지정할 수 없다.

- **202** 예약을 접수했다. 응답 본문은 없다. 같은 횟수로 대기 중인 수동 예약은 기존 예약을 유지한다. 실제 발송은 별도 작업이 담당하고 SES 접수와 수신 여부는 별도로 확인한다.
- **400** 횟수가 없거나 양수가 아니거나 URL·쿼리 형식이 잘못됐다.
- **404** 발송이 활성화된 상태에서 해당 이메일 발송 ID를 찾을 수 없다.
- **409** 발송 중지, 가동 기준 이전의 기록, 횟수 불일치, 진행 중·종료된 건, 재시도 불가 사유, 수신 자격 상실, 업무 기한 경과 등으로 예약할 수 없다. 최신 목록을 다시 확인한다.

다시 보낼 때도 현재 수신 설정과 업무 상태를 검사한다. 야간 추천은 기한 안에 발송할 수 있는 다음 오전 9시(한국 시각)까지 미룬다. 한도 소진 코드는 수동 발송 결과가 나올 때까지 유지한다. 횟수는 실제 선점할 때만 증가한다. 수동 발송도 일시 실패하면 운영자가 갱신된 횟수를 보고 다시 판단한다.

새 예약과 같은 트랜잭션에 `audit_event`를 한 건 기록한다. 대상은 `NOTIFICATION_DELIVERY`, 동작은 `REQUEST_EMAIL_RETRY`, 목적은 `NOTIFICATION_MANAGEMENT`다. 동일 예약을 다시 요청한 경우 기록을 중복 생성하지 않는다.
