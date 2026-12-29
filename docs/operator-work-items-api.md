# 운영자 통합 업무 현황

`GET /api/v1/admin/work-items`는 운영자가 처리할 업무를 한 번에 조회한다. 로그인하지 않으면 401, 원장·강사는 403이다. 원문과 증빙을 열람하거나 상태를 변경하지 않는다. 화면에서 업무를 선택한 뒤에는 각 상세 API가 권한과 열람 기록을 관리한다.

## 조회 조건

예를 들어 `GET /api/v1/admin/work-items?type=REPORT&urgent=true&q=RPT-2026&size=10`으로 긴급 신고 중 해당 번호가 포함된 건을 찾는다.

| 항목 | 동작 |
| --- | --- |
| `type` | 아래 업무 코드 중 하나. 생략하면 전체 |
| `urgent` | `true`는 긴급, `false`는 일반. 생략하면 모두 |
| `q` | 최대 64자. 업무명·유형 코드·표시 번호의 일부 또는 정확한 업무 UUID로 찾는다. 영문 대소문자는 구분하지 않는다 |
| `size` | 기본 10, 허용 1~50 |
| `cursor` | 동일 조건의 직전 응답에서 받은 `nextCursor`. 검색 조건을 바꾸면 처음부터 다시 읽는다 |

알 수 없는 유형, 잘못된 커서·크기, 길이를 넘긴 검색어는 400으로 거부한다. 학원명, 회원 ID, 연락처, 신고·메모 원문, 수신 주소와 발송 오류 원문은 검색하거나 응답하지 않는다.

## 표시 기준과 이동

| type | 대기 시작과 대상 | 긴급 | destination과 id |
| --- | --- | --- | --- |
| `VERIFICATION` | [학원 검수](academy-api.md) 중 PENDING 회차의 신청 시각 | 24시간 | `VERIFICATION_DETAIL` 검수 ID |
| `RECOMMENDATION_WAITING` | [추천 대기](operator-api.md) 공고의 모집 시작·재개, 학원 승인, 마지막 자리 해제 중 가장 늦은 시각. 검수 보류·마감 공고 제외 | 24시간 | `JOB_DETAIL` 공고 ID |
| `SCHEDULE_DELAYED` | [일정 지연](operator-api.md) 매칭에서 현재 회차의 다음 조율 행동을 기다리기 시작한 시각. 24시간이 지난 건만 표시 | 24시간 | `MATCH_DETAIL` 매칭 ID |
| `HIRING_DISPUTE` | [미처리 채용 이의](interview-api.md)의 접수 시각 | 24시간 | `HIRING_DISPUTES` 목록에서 매칭 ID로 선택 |
| `REPORT` | [미처리 신고](safety-api.md)의 접수 시각. NEW와 REVIEWING 모두 포함 | 1시간 | `REPORT_DETAIL` 신고 ID |
| `EMAIL_FAILURE` | [이메일 발송 실패](notification-email-admin-api.md) 중 EMAIL·FAILED의 최종 실패 시각. 재예약하면 제외 | 1시간 | `FAILED_EMAILS` 목록에서 발송 ID로 선택 |

긴급 기준 시각 `urgentAt`에 도달한 순간부터 긴급이다. 그 시각이 빠른 순으로 정렬해 긴급 업무를 먼저 보여 준다. 같으면 유형 코드와 UUID 순으로 정한다. 경과 시간 `elapsedMinutes`는 대기 시작부터 지난 온전한 분이다. `number`는 공고·매칭·신고의 표시 번호 문자열이며 검수와 발송 실패는 null이다.

`errorCode`는 이메일 발송 실패의 표준 오류 코드다. 기존 [실패 목록](notification-email-admin-api.md)과 같은 기준으로 분류하며 알 수 없는 값은 `UNCLASSIFIED`로 반환한다. 다른 업무에서는 null이다.

## 응답 예시

```json
{
  "items": [
    {
      "type": "REPORT",
      "id": "40e3e7dc-34e6-425c-938e-ae17580eb660",
      "number": "RPT-2026-0001",
      "destination": "REPORT_DETAIL",
      "waitingSince": "2026-12-29T01:00:00Z",
      "elapsedMinutes": 70,
      "urgentAt": "2026-12-29T02:00:00Z",
      "urgent": true,
      "errorCode": null
    }
  ],
  "nextCursor": null,
  "totalCount": 1,
  "urgentCount": 1,
  "countsByType": {
    "VERIFICATION": {"totalCount": 0, "urgentCount": 0},
    "RECOMMENDATION_WAITING": {"totalCount": 0, "urgentCount": 0},
    "SCHEDULE_DELAYED": {"totalCount": 0, "urgentCount": 0},
    "HIRING_DISPUTE": {"totalCount": 0, "urgentCount": 0},
    "REPORT": {"totalCount": 1, "urgentCount": 1},
    "EMAIL_FAILURE": {"totalCount": 0, "urgentCount": 0}
  }
}
```

모든 건수는 유형·긴급도·검색어를 적용한 전체 결과를 기준으로 한다. 커서 이전의 항목도 집계한다. 결과가 없는 유형은 0으로 표시하고 마지막 페이지에서는 `nextCursor`가 null이다.

한 요청 안에서는 같은 DB 조회 시점과 기준 시각으로 목록과 건수를 계산한다. 새 요청은 최신 상태를 반영하므로 처리·신규 접수로 건수가 달라질 수 있다. 직전 페이지의 마지막 업무가 처리됐어도 그 행을 다시 찾지 않고 다음 항목부터 읽는다. 각 모듈에서 최대 100건씩 나누어 읽고 페이지 크기보다 한 건 더 보관한다. 전체 건수를 위해 조건에 해당하는 원본을 끝까지 조회한다.
