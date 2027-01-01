# 면접 일정과 정보 공개, 채용 결과 API

[추천](recommendation-api.md)에 양쪽 모두 면접 희망으로 답하면 같은 매칭 ID로 면접이 열린다. 면접 당사자는 자신의 기록만 본다. 운영자 대리 기록은 별도 주소를 사용한다. [공통 규칙](convention/api-convention.md)에 따라 웹은 쿠키와 변경 요청의 CSRF 토큰을, 앱은 Bearer 토큰을 사용한다.

| 순서 | 요청 | 대상 | 성공 |
| --- | --- | --- | --- |
| 1 | `GET /api/v1/interviews?size=10` | 원장·강사 | `200` 내 면접 목록 |
| 2 | `GET /api/v1/interviews/{id}` | 원장·강사 | `200` 현재 일정과 익명 조건 |
| 3 | `POST /api/v1/interviews/{id}/slots` | 해당 원장 | `201` 저장된 일정 회차와 후보 ID |
| 4 | `POST /api/v1/interviews/{id}/select-slot` | 해당 강사 | `200` 후보 선택 |
| 5 | `POST /api/v1/interviews/{id}/request-slots` | 해당 강사 | `200` 다른 후보 요청 |
| 6 | `POST /api/v1/interviews/{id}/confirm` | 해당 원장 | `200` 일정 확정 |
| 7 | `POST /api/v1/interviews/{id}/reschedule` | 원장·강사 | `200` 기존 일정 해제 |
| 8 | `POST /api/v1/interviews/{id}/cancel` | 원장·강사 | `200` 면접 취소 |
| 9 | `GET /api/v1/accounts/me/contact` | 강사 | `200` 본인 연락처와 버전 |
| 10 | `PATCH /api/v1/accounts/me/contact` | 강사 | `200` 본인 성명·연락처 저장 |
| 11 | `GET /api/v1/interviews/{id}/disclosure` | 원장·강사 | `200` 본인 미리보기 |
| 12 | `POST /api/v1/interviews/{id}/disclosure/consent` | 원장·강사 | `200` 본인 동의와 공개 가능 여부 |
| 13 | `GET /api/v1/interviews/{id}/disclosure/status` | 원장·강사 | `200` 동의·열람 가능 여부, 기한과 변경 식별 값 |
| 14 | `PATCH /api/v1/interviews/{id}/venue` | 원장 | `200` 변경 후 원장 미리보기 |
| 15 | `GET /api/v1/interviews/{id}/disclosure/counterpart` | 원장·강사 | `200` 상대가 공개한 항목과 해당 시점의 변경 식별 값 |
| 16 | `POST /api/v1/interviews/{id}/attendance` | 해당 원장 | `200` 현재 일정의 진행 여부 기록 |
| 17 | `POST /api/v1/admin/interviews/{id}/attendance` | 운영자 | `200` 원장 대신 기록 |
| 18 | `POST /api/v1/interviews/{id}/hiring-result` | 해당 원장 | `200` 채용 결과 보고 |
| 19 | `POST /api/v1/admin/interviews/{id}/hiring-result` | 운영자 | `200` 대리 보고 |
| 20 | `GET /api/v1/interviews/hiring-results?size=10` | 원장·강사 | `200` 진행한 내 면접 결과 목록 |
| 21 | `GET /api/v1/interviews/{id}/hiring-result` | 원장·강사 | `200` 현재 결과와 기한 |
| 22 | `POST /api/v1/interviews/{id}/hiring-response` | 해당 강사 | `200` 채용 확인 또는 이의 접수 |
| 23 | `GET /api/v1/admin/hiring-disputes` | 운영자 | `200` 미처리 이의 목록 |
| 24 | `POST /api/v1/admin/hiring-disputes/{id}/resolve` | 운영자 | `200` 양측 확인 후 최종 결과 |

운영자는 [매칭 조회](operator-api.md#매칭과-면접)에서 대리 기록할 매칭과 현재 일정 회차·확정 후보를 찾는다. 저장 직전에는 이 API에서 다시 검증한다.

`id`는 매칭 UUID다. 면접 목록 항목·상세의 `summary` 및 채용 결과 응답의 `roundId`는 해당 면접이 성사된 추천 회차 UUID다. [종료된 면접의 신고 대상 조회](safety-api.md#면접-신고-대상-조회)로 이전 회차도 확인할 수 있다. `matchNo`는 화면에 표시할 익명 번호다. `scheduleVersion`은 이번 면접의 일정 회차로, 추천 회차와 독립적으로 바뀐다.

## 조건을 바꾼 뒤

[조건 미리보기와 저장](condition-api.md)의 결과가 유지라면 기존 일정을 계속 사용한다. `GET /api/v1/interviews/{id}`의 `job`, `instructor`는 성사된 회차의 원래 조건이다. `conditionChanges`에는 해당 회차가 성사된 뒤 유지된 변경만 시간순으로 담는다. 최초에는 빈 배열이다.

각 변경의 형식은 [추천 상세의 change](recommendation-api.md)와 같다. 원장 변경 시 공고 과목·수강 대상·근무지와 공고 조건을, 강사 변경 시 희망 조건 중 공개 가능한 값을 제공한다. `CONDITION_CHANGE_NOTICE`는 변경 상대에게만 보낸다. 다시 응답할 필요는 없다.

취소되면 양측에 `INTERVIEW_CONDITION_CANCELLED` 알림을 남기며 활성 목록과 상세에서 제외한다. 이후 공개 정보 열람은 404다. 이미 시작된 면접, 진행 여부와 채용 결과는 조건 변경으로 수정하지 않는다.

## 양측 면접 희망 직후

목록은 최근에 면접이 성사된 순으로 정렬한다. 시각이 같으면 성사된 추천 회차 ID의 내림차순이다. `size`는 기본 10, 허용 범위 1~50이다. 다음 요청은 받은 `nextCursor`를 그대로 `cursor`에 넣는다. 값이 `null`이면 마지막 페이지다.

```json
{
  "items": [
    {
      "id": "5faf8cf3-564f-44ce-8114-a99431fa1dce",
      "roundId": "bd835435-6ea5-435a-8318-f21700df294d",
      "matchNo": 482131,
      "matchedAt": "2026-12-22T02:00:00Z",
      "state": "SCHEDULING",
      "scheduleVersion": 1,
      "workRegionId": "4719010100",
      "subjects": ["ART"],
      "grades": ["ELEM_HIGH", "ELEM_LOW"],
      "needsProposal": true,
      "selectedSlotId": null,
      "awaitingOwnerConfirmation": false,
      "confirmedAt": null,
      "canReviewDisclosure": false,
      "academyUnderReview": false,
      "canCancel": true,
      "slots": []
    }
  ],
  "nextCursor": null
}
```

| 화면에서 확인할 값 | 의미 |
| --- | --- |
| `academyUnderReview` | 재검수 대기 또는 보완 요청 중이면 참이다. 익명 조건은 유지하고 장소는 조회하지 않는다. 원장 응답의 `venue`는 `null`이고 강사에게는 해당 필드가 없다. |
| `canCancel` | 조율 중이거나 확정 일정 시작 전이면 재검수 중에도 양측이 취소할 수 있다. |
| `SCHEDULING`과 빈 `slots` | 아직 후보를 제시하지 않았다. 재검수 중에는 후보 입력을 열지 않는다. |
| `available` | 조율 중에 유효한 선택이 없고 현재 시각이 해당 후보 시작 전이면 참이다. |
| `needsProposal` | 조율 중이며 아직 제시하지 않았거나 모든 후보가 만료됐다. 원장에게 입력 화면을 열어 준다. |
| `CONFIRMED` | 일정이 확정되어 추가 제시와 선택을 할 수 없다. `selectedSlotId`와 같은 후보가 확정 일정이다. |

재검수 중에도 기존 추천은 원래 기한 안에 응답할 수 있다. 양측이 희망하면 조율 대기 일정이 생긴다. 재승인 전까지 `needsProposal`, `available`, `awaitingOwnerConfirmation`, `canReviewDisclosure`는 거짓이다. 기존 선택과 확정 시각은 보존한다. 후보 제시·선택·확정, 재조율과 정보 공개 요청은 404로 거절한다. 취소는 기존 회차·상태·선택을 그대로 확인한다. 재승인해도 종료된 공개 동의는 복구하지 않는다.

취소·종료한 면접과 조회 자격을 잃은 면접은 목록에서 빠진다. 양측의 계정 상태, 제재, 양방향 차단, 학원 승인·소유권, 강사의 학원 제외를 다시 확인한다.

## 원장이 후보 3개 제시

상세에서 읽은 `summary.scheduleVersion`을 보낸다. 시각은 UTC 기준 ISO 8601 형식이다. 아래 첫 후보는 한국 시간 12월 24일 오후 2시부터 2시 30분까지다.

```json
{
  "scheduleVersion": 1,
  "slots": [
    {"startAt": "2026-12-24T05:00:00Z", "endAt": "2026-12-24T05:30:00Z"},
    {"startAt": "2026-12-24T05:30:00Z", "endAt": "2026-12-24T06:30:00Z"},
    {"startAt": "2026-12-25T07:00:00Z", "endAt": "2026-12-25T07:30:00Z"}
  ]
}
```

- 시작과 종료는 정각 또는 30분이며 한 후보는 최소 30분이다. 모두 미래에 시작해야 한다. 중복과 겹침은 거절하며 끝나는 시각에 다음 후보가 시작할 수 있다.
- 요청 본문 최상위의 `venue`를 생략하거나 비우면 공고를 등록한 학원 주소를 쓴다. 다른 장소를 지정할 때만 `"venue": "별관 상담실"`처럼 함께 보낸다. 원장이 직접 지정한 장소는 앞뒤 공백을 제거한다.
- 최초 제시는 현재 회차에 저장한다. 한 후보라도 남아 있으면 다른 후보나 장소로 바꿀 수 없다. 전부 만료되면 현재 회차 번호로 새 후보를 제출하고 서버가 회차를 하나 올린다. 이전 후보는 보존한다.

성공 응답의 `slotIds`는 시작 시각 순서다. 현재 회차에 같은 시간·장소를 다시 보내면 순서가 달라도 같은 ID를 반환하며 이력과 알림을 다시 만들지 않는다. 재제시 후 회차가 바뀌었다면 이전 번호로 보낸 재시도는 `409`이므로 상세를 다시 읽는다.

```json
{
  "id": "5faf8cf3-564f-44ce-8114-a99431fa1dce",
  "scheduleVersion": 1,
  "slotIds": ["ca9e1b30-0e3b-4757-9d20-ee913ddccced", "d23c2933-9d94-4d12-9c04-504ee17a3aa4", "fa30a079-59d2-4e9c-b007-41c9e434ba4e"]
}
```

## 강사가 상세에서 후보 확인

12월 24일 05:00 UTC에 조회한 예시다. 첫 후보는 시작 시각에 도달해 선택할 수 없다. `summary.slots`는 면접 후보이고 `job.slots`와 `instructor.slots`는 추천 당시 주간 수업 조건이다.

```json
{
  "summary": {
    "id": "5faf8cf3-564f-44ce-8114-a99431fa1dce",
    "roundId": "bd835435-6ea5-435a-8318-f21700df294d",
    "matchNo": 482131,
    "matchedAt": "2026-12-22T02:00:00Z",
    "state": "SCHEDULING",
    "scheduleVersion": 1,
    "workRegionId": "4719010100",
    "subjects": ["ART"],
    "grades": ["ELEM_HIGH", "ELEM_LOW"],
    "needsProposal": false,
    "selectedSlotId": null,
    "awaitingOwnerConfirmation": false,
    "confirmedAt": null,
    "canReviewDisclosure": false,
    "academyUnderReview": false,
    "canCancel": true,
    "slots": [
      {
        "id": "ca9e1b30-0e3b-4757-9d20-ee913ddccced",
        "startAt": "2026-12-24T05:00:00Z",
        "endAt": "2026-12-24T05:30:00Z",
        "available": false
      },
      {
        "id": "d23c2933-9d94-4d12-9c04-504ee17a3aa4",
        "startAt": "2026-12-24T05:30:00Z",
        "endAt": "2026-12-24T06:30:00Z",
        "available": true
      },
      {
        "id": "fa30a079-59d2-4e9c-b007-41c9e434ba4e",
        "startAt": "2026-12-25T07:00:00Z",
        "endAt": "2026-12-25T07:30:00Z",
        "available": true
      }
    ]
  },
  "job": {
    "workType": "REGULAR",
    "payUnit": "HOURLY",
    "payMin": 22000,
    "payMax": 30000,
    "minCareerMonths": 0,
    "slots": [
      {"weekday": 2, "startMin": 900, "endMin": 1020}
    ],
    "term": {"type": "LONG", "startOn": null, "startNegotiable": true, "endOn": null},
    "extraDuties": ["NONE"],
    "adjustments": {
      "teaching": "REQUIRED",
      "schedule": "REQUIRED",
      "term": "NEGOTIABLE",
      "pay": "REQUIRED",
      "career": "NEGOTIABLE",
      "duties": "REQUIRED"
    }
  },
  "instructor": {
    "teaching": [
      {"subject": "ART", "grade": "ELEM_HIGH"},
      {"subject": "ART", "grade": "ELEM_LOW"}
    ],
    "workTypes": ["REGULAR"],
    "minimumPay": 32500,
    "careerMonths": 12,
    "slots": [
      {"weekday": 2, "startMin": 840, "endMin": 1080}
    ],
    "term": {"type": "LONG", "startOn": null, "startNegotiable": true, "endOn": null},
    "extraDuties": ["NONE"],
    "adjustments": {
      "teaching": "REQUIRED",
      "region": "REQUIRED",
      "schedule": "REQUIRED",
      "pay": "NEGOTIABLE",
      "duties": "REQUIRED"
    }
  },
  "conditionChanges": []
}
```

- 원장 본인의 상세에만 최상위 `venue`가 추가된다. 직접 지정한 장소 또는 학원 주소다. 강사용 상세와 양쪽 목록에 장소·주소·장소 유형 필드는 없다. 양쪽 모두 상대의 이름, 연락처, 회원·학원 ID와 자유 문구는 받지 않는다.
- 제시가 저장되면 강사에게 `SLOT_SELECT_REQUEST`를 남긴다. 조율 중 마지막 후보까지 만료되면 정기 점검에서 원장에게 `SLOT_REPROPOSE_REQUEST`를 회차당 한 번 남긴다. 점검 전에 다시 제시하거나 확정·취소되면 지난 회차에는 알리지 않는다.

## 강사의 선택과 다른 일정 요청

| POST 경로 | JSON 요청 | 처리 |
| --- | --- | --- |
| `/api/v1/interviews/{id}/select-slot` | `{"scheduleVersion":1,"slotId":"d23c2933-9d94-4d12-9c04-504ee17a3aa4"}` | 현재 후보 중 하나를 고르고 원장의 확인을 기다린다. |
| `/api/v1/interviews/{id}/request-slots` | `{"scheduleVersion":1}` | 선택 가능한 후보가 남았지만 모두 맞지 않을 때 다음 회차로 넘어간다. |

두 요청 모두 성공하면 `200`과 `id`, `scheduleVersion`, `state`, `selectedSlotId`를 반환한다. 당사자인 강사만 제출할 수 있다. 다른 면접의 후보, 이전 회차, 시작된 후보, 유효한 선택을 바꾸는 요청은 `409`로 거절한다.

- 선택 후에도 상태는 `SCHEDULING`이다. 목록과 상세에서 `awaitingOwnerConfirmation`이 참이 되고 `selectedSlotId`에 선택한 ID가 표시된다. 같은 선택을 반복해도 알림은 한 번만 저장한다.
- 선택한 시간이 확정 전에 시작하면 선택 표시가 사라진다. 남은 유효 후보를 고르거나 다른 일정을 요청할 수 있다. 전부 만료되면 기존 재제시 절차를 따른다.
- 다른 일정 요청은 회차를 하나 올리고 선택과 장소를 비운다. 원장은 새 번호로 후보를 제시한다. 새 회차에 후보가 등록되기 전 같은 요청을 재전송해도 회차가 다시 올라가지 않는다.

## 원장 최종 확인

`POST /api/v1/interviews/{id}/confirm`에 강사가 선택한 `slotId`와 `scheduleVersion`을 보낸다. 원장이 확인하기 전에 시간이 시작됐거나 선택과 다른 후보를 보내면 `409`다.

- 성공하면 `200`과 `id`, `scheduleVersion`, `state: CONFIRMED`, `selectedSlotId`를 돌려준다. 같은 확정을 반복해도 진행 이력과 양측의 `INTERVIEW_CONFIRMED` 알림은 추가되지 않는다.
- 목록과 상세에서 `confirmedAt`은 원장의 현재 확정 시각이다. `canReviewDisclosure`가 참이면 **본인 정보 공개 동의 절차**로 안내한다. 이 값만으로는 상대 정보를 열람할 수 없다.

## 재조율과 취소

두 요청의 본문은 동일하다. 최신 상세에 표시된 값을 그대로 보낸다. 선택한 시간이 없을 때는 `selectedSlotId`가 `null`이다.

```json
{"scheduleVersion":1,"state":"CONFIRMED","selectedSlotId":"d23c2933-9d94-4d12-9c04-504ee17a3aa4"}
```

- 강사가 선택한 뒤에는 양측 누구나 재조율할 수 있다. 선택 전에는 강사의 `request-slots`를 사용한다. 기존 일정과 동의가 즉시 해제된다고 요청 전에 안내한다. 성공 시 `SCHEDULING`과 다음 회차를 받는다. 원장 제시, 강사 선택, 원장 확인을 다시 진행한다.
- 취소는 조율 중이거나 확정 후 시작 전이면 가능하다. 상대의 승인을 기다리지 않는다. 성공 시 `CANCELLED`로 응답하고 매칭을 종료한다. 상대에게만 취소 사실을 알린다. 학원 제외도 시작 전이면 같은 방식으로 취소하되 제외 사실을 알리지 않는다.
- 두 응답 모두 `id`, `scheduleVersion`, `state`, `selectedSlotId`를 반환한다. 회차·상태·선택이 바뀌었거나 확정한 시간이 시작된 경우 `409`를 받으면 다시 조회한다. 직후 동일한 요청을 반복해도 이력·알림이 늘지 않는다.

## 강사 본인 연락처

`GET /api/v1/accounts/me/contact`의 결과는 아래와 같은 형태다. 가입 직후 `name`과 `phone`은 비어 있을 수 있다. 같은 경로에 `PATCH`로 두 값과 조회했던 `infoVersion`을 보낸다.

```json
{"infoVersion":1,"name":"테스트강사","phone":"010-0000-0001"}
```

성명은 80자 이내다. 전화번호는 공백과 하이픈을 지운 8~11자리 숫자로 저장한다. 실제 값이 바뀌면 버전이 오르고 기존 강사 동의가 종료된다. 문자 인증은 하지 않는다. 저장 후 미리보기를 다시 읽어 본인 번호를 확인하고 면접별로 동의한다.

## 정보 공개 동의

1. **본인 미리보기**에서 `own`의 실제 값과 `notice`를 표시한다. `counterpartFields`는 상대가 공개할 항목의 종류다. 원장의 `own`에는 `academyName`, `academyContact`, `venue`만, 강사에게는 `name`, `phone`만 있다. 학원 연락처는 담당자 번호다. `complete`가 거짓이면 본인 정보를 먼저 채운다.
2. **동의 제출**은 본인이 체크한 뒤 아래처럼 `agree`와 미리보기의 `preview` 객체만 보낸다. 연락처나 장소 원문은 보내지 않는다. 아래는 성명과 연락처를 처음 저장한 강사의 예다.
3. **미리보기 안의 `status`와 동의 제출 결과**는 `myConsent`와 `bothConsented`만 담는다. 두 번째 동의가 성립할 때 두 사람에게 `DISCLOSURE_READY`를 한 번씩 남긴다. 열람 버튼을 표시할 때는 [공개 상태 조회](#공개-상태-조회)로 현재 자격을 확인한다.

```json
{
  "agree": true,
  "preview": {
    "scheduleVersion": 1,
    "slotId": "d23c2933-9d94-4d12-9c04-504ee17a3aa4",
    "fields": ["NAME", "PHONE"],
    "noticeVersion": "v2",
    "accountInfoVersion": 2,
    "academyInfoVersion": null,
    "venueVersion": null,
    "revision": 0
  }
}
```

원장의 `fields`는 `["ACADEMY_NAME","ACADEMY_CONTACT","VENUE"]`이고 학원·장소 버전도 함께 보낸다. `revision`은 해당 당사자의 종료된 동의 수다. 숫자를 직접 만들지 않는다. 이전 동의가 종료되면 같은 내용도 새로 확인해야 한다. 양식·회차·후보·입력 버전이 바뀌면 `409`를 받고 미리보기부터 다시 시작한다.

| 변경 사유 | 기존 동의 처리 |
| --- | --- |
| 공개 안내문 v1에서 v2로 변경 | 기존 v1 동의자만 최신 미리보기를 다시 조회하고 직접 동의한다. 이미 유효한 v2 동의는 유지한다. 양쪽 모두 유효하게 동의할 때까지 상대 정보 열람은 `404`를 반환한다. |
| 강사 성명·연락처 또는 학원 담당자 연락처 | 정보를 바꾼 쪽만 종료 |
| 재조율·면접 취소·학원 제외·학원 재검수 | 양쪽 종료. 제외를 풀거나 재승인해도 자동 복구하지 않는다. |
| 원장이 면접 장소만 변경 | 기존 동의와 일정 유지. 강사에게 주소 없이 `INTERVIEW_PLACE_CHANGED`로 안내 |
| 차단·제재·계정 비활성·학원 미승인 | 자격 확인에서 접근을 차단한다. [회원 차단·정지·탈퇴](safety-api.md) 시 이미 채용된 건까지 양측의 유효한 동의를 종료한다. |

## 면접 장소 변경

확정한 면접 시작 전까지 원장이 `PATCH /api/v1/interviews/{id}/venue`에 현재 미리보기의 네 값과 새 장소를 보낸다. 빈 문자열로 보내면 학원 주소를 쓴다. 변경 후 이전 장소를 본 원장이 제출한 동의는 거절한다.

```json
{
  "scheduleVersion": 1,
  "slotId": "d23c2933-9d94-4d12-9c04-504ee17a3aa4",
  "venueVersion": 0,
  "academyInfoVersion": 1,
  "venue": "면접실 2"
}
```

## 오류 처리

| 응답 | 화면에서 할 일 |
| --- | --- |
| `400 REQUEST_INVALID` | 후보 수, 시각·길이·겹침, 양의 회차 번호, 페이지 크기와 커서를 확인한다. |
| `401 AUTH_LOGIN_REQUIRED` | 로그인을 확인한다. |
| `403 AUTH_FORBIDDEN` | 원장만 제시·확정·장소 변경을, 강사만 선택·다른 시간 요청·본인 연락처 입력을 할 수 있다. 운영자는 대리 동의할 수 없다. |
| `404 RESOURCE_NOT_FOUND` | 없는 면접이나 접근할 수 없는 면접을 목록에서 제거한다. 제한 사유를 추측해 표시하지 않는다. |
| `409 STATE_CONFLICT` | 현재 회차·진행 상태와 후보를 다시 확인한다. 기본 주소가 없으면 직접 장소를 정한다. |

[기능 요구사항](functional-requirements.md) · [처리 흐름](sequence/05-interviews/01-slots-propose.md) · [ERD](erd.md)

## 공개 상태 조회

`GET /api/v1/interviews/{id}/disclosure/status`에 면접 또는 채용 결과의 매칭 `id`를 사용한다. 확정한 면접과 실제 진행을 기록한 면접 모두 조회할 수 있다. 진행 후에는 기존 면접 상세와 본인 미리보기를 거치지 않는다. 종료된 면접에서는 새로 동의할 수 없다.

강사가 채용 확정 후 조회한 예시다. 비교 값은 설명을 위해 줄였다.

```json
{
  "myConsent": true,
  "bothConsented": true,
  "canViewCounterpart": true,
  "viewableUntil": "2027-01-08T06:00:00Z",
  "disclosureVersion": "fH4R0q1p",
  "venueRevision": "F6v_L77b"
}
```

| 필드 | 사용 기준 |
| --- | --- |
| `myConsent`, `bothConsented` | 본인과 양측의 현재 유효한 동의다. 두 동의가 있어도 상대방의 필수 항목이 비어 있으면 열람할 수 없다. |
| `canViewCounterpart` | 서버가 현재 열람을 허용할 때만 참이다. 원문 요청 때도 다시 판단한다. |
| `viewableUntil` | 열람이 허용되고 확정 시각이 정해졌을 때만 반환하는 UTC 만료 시각이다. 이 시각부터 열람을 중단한다. 그 외에는 `null`이다. |
| `disclosureVersion` | 열람 가능한 공개 묶음의 비교용 문자열이다. 재동의나 강사에게 보이는 장소 변경을 감지한다. 열람 불가 시 `null`이다. |
| `venueRevision` | 강사가 열람할 수 있을 때만 제공하는 장소 비교용 문자열이다. 원장 또는 열람 불가 시 `null`이다. 장소 편집 요청의 숫자 `venueVersion`과 구분한다. |

- 결과가 `PENDING`, `UNDECIDED`, `AWAITING_CONFIRMATION`이면 양측 동의와 자격을 검사한다. 자동 확정 기한이 지났다면 작업 처리 전이라도 원래 기한부터 7일을 센다. 화면에서 7일을 따로 더하지 않는다.
- 결과를 볼 수 있는 당사자도 미채용, 이의 접수 또는 기한 만료 시 상태는 `200`과 `canViewCounterpart: false`, 원문은 `404`다. 차단·학원 제외·재검수 등으로 접근할 수 없거나 다른 회원의 매칭이면 상태도 `404`다. 일반 운영자는 `403`이다.
- 상태 응답에는 개인정보 원문이 없고 `VIEW_PRIVATE` 감사가 추가되지 않는다. 상태와 원문은 모두 `Cache-Control: no-store`다. 결과 목록의 모든 항목을 반복 호출하지 않고 사용자가 선택한 건만 확인한다.

## 상대 정보 열람

양쪽이 동의한 뒤에만 `GET /api/v1/interviews/{id}/disclosure/counterpart`를 호출한다. 이 주소는 읽기 전용이다. 동의 상태나 면접 목록의 응답으로 연락처를 대신 표시할 수 없다.

| 요청자 | 응답 필드 |
| --- | --- |
| 해당 원장 | `name`, `phone`, `disclosureVersion` |
| 해당 강사 | `academyName`, `academyContact`, `venue` (별도 장소가 없으면 학원 주소), `disclosureVersion`, `venueRevision` |

원문 응답 자체의 비교 값을 기준으로 삼는다. 조회 직전 받은 상태와 다르면 기존 응답을 폐기하고 상태를 다시 확인한다. 원문을 표시하는 동안에는 약 4초마다 상태만 확인한다. 기한 도달, 열람 불가, 조회 실패 또는 버전 변경 시 즉시 화면과 메모리에서 원문을 지운다. 두 버전은 같은 매칭·같은 계정 안에서 일치 여부만 비교한다.

강사의 `venueRevision`이 바뀌었다면 장소 변경을 안내한다. 그 외 공개 정보가 바뀌었다면 일반 변경 안내를 표시한다. 원문은 사용자가 다시 눌러야 요청한다. 화면을 닫거나 매칭이 달라지면 처리 중인 요청을 취소하고 뒤늦게 도착한 응답도 무시한다.

- 매번 현재 회차·확정 후보·양측 동의·원본 버전과 접근 자격을 다시 검사한다. 기존 동의가 유효하더라도 채용 확정 시각부터 7일이 되는 순간 양측 모두 `404`다. 무응답 확정은 원래 확인 기한부터 센다. 작업이 늦어져도 열람 기간은 늘지 않는다. 일반 운영자는 `403`, 제3자·한쪽만 동의·자격 상실·이의 접수는 `404`다.
- 인증한 요청의 허용과 거부를 `VIEW_PRIVATE`로 감사한다. 감사 저장 실패 시 값을 반환하지 않는다. 응답은 `Cache-Control: no-store`로 보낸다. 화면을 벗어나거나 다시 조회할 때 이전 원문을 지운다.

## 면접 진행 여부

예정 **종료 시각부터** 확정된 일정에 한해 기록한다. 시간이 지나도 자동 완료하지 않는다. 전화·화상으로 실제 면접을 마쳤다면 `HELD`다. 원장과 운영자 모두 화면에서 본 현재 회차와 확정 후보를 보낸다.

```json
{
  "scheduleVersion": 1,
  "slotId": "ca9e1b30-0e3b-4757-9d20-ee913ddccced",
  "status": "NOT_HELD",
  "reason": "NO_SHOW",
  "next": "RESCHEDULE"
}
```

| 입력 | 처리 |
| --- | --- |
| `HELD` | `reason`, `next`는 생략한다. 면접을 닫고 매칭과 유효 동의를 유지한다. 채용 결과를 기록할 수 있다. |
| `NOT_HELD` + `RESCHEDULE` | 미진행 이력만 보존하고 선택과 동의를 해제한다. 원장이 새 회차에서 후보를 제시한다. |
| `NOT_HELD` + `CLOSE` | 매칭을 `INTERVIEW_NOT_HELD`로 종료하고 양쪽에 종료 사실을 알린다. |

미진행이면 사유 `CANCELLED`(일정 취소), `NO_SHOW`(상대 불참), `OTHER`(기타) 중 하나와 후속 선택이 모두 필수다. 잘못된 조합은 `400`이다. 미확정·종료 전·지난 회차나 상충하는 기록은 `409`다. 같은 기록자가 동일 요청을 즉시 재전송해도 이력과 알림은 한 번만 저장한다.

응답은 `status`, `next`, 처리 후의 `scheduleVersion`을 담는다. 예시에서는 2회차가 열린다. 사유는 강사에게 공개하지 않는다.

## 채용 결과

`HELD`를 기록한 뒤부터 별도 결과 목록과 상세에서 확인한다. 목록은 매칭 ID 오름차순이다. `size`는 1~50이며 다음 페이지는 받은 `nextCursor`를 `cursor`로 전달한다. 강사와 원장 모두 상대 연락처·사유·기록자 없이 결과만 받는다.

**원장의 공고 확인과 모집 종료 선택**

1. 원장 본인의 결과 목록(`GET /api/v1/interviews/hiring-results`) 각 항목과 상세(`GET /api/v1/interviews/{id}/hiring-result`), 보고 응답에 `jobRequestId`(공고 UUID)가 포함된다. `id`는 매칭 ID, `roundId`는 추천 회차 ID다. 강사 응답과 운영자 대리 보고·이의 처리 응답에는 `jobRequestId` 필드가 없다.
2. 원장이 채용을 선택하면 `GET /api/v1/job-requests/{jobRequestId}`로 [공고 상세](job-api.md#채용-보고와-함께-모집-종료)의 `status`와 `rowVersion`을 확인한다. `OPEN`·`PAUSED`일 때만 모집 종료 여부를 묻는다.
3. `POST /api/v1/interviews/{id}/hiring-result`에 `outcome: HIRED`와 `closeJob`을 보낸다. 종료를 선택하면 `closeJob: true`와 함께 `rowVersion`을 `jobVersion`으로 보낸다. 모집을 유지하거나 이미 `CLOSED`이면 `closeJob: false`로 보내고 `jobVersion`은 생략한다.
4. 서버는 매칭에 연결된 공고만 종료한다. 보고 요청에 공고 ID를 보내거나 공고 종료 API를 따로 호출하지 않는다. 공고 버전이 달라져 `409 STATE_CONFLICT`가 발생하면 보고와 종료가 모두 취소된다. 채용 결과와 공고를 다시 조회하고 원장의 선택을 다시 확인한다.

**원장이 채용과 모집 종료를 함께 선택한 예**

```json
{
  "outcome": "HIRED",
  "closeJob": true,
  "jobVersion": 1
}
```

- 모집을 종료해도 다른 매칭은 유지한다. 같은 보고를 재전송하면 기존 결과를 돌려주고 모집 종료 이력과 알림을 중복 생성하지 않는다.
- 운영자 대리 보고는 모집을 닫을 수 없다. `NOT_HIRED`는 해당 매칭과 양측 동의만 종료한다. `UNDECIDED`이면 3일 후에도 그대로일 때 원장에게 한 번만 알린다.
- `UNDECIDED`에서 채용·미채용으로 변경할 때만 `reason`(공백 제외 내용 필요, 최대 500자)을 함께 보낸다. 사유는 운영 이력에만 남긴다. 일반 보고로 이미 처리한 결과나 이의 확인 중인 건을 덮어쓸 수 없다.

**원장의 보고 직후 응답 예**

```json
{
  "id": "5faf8cf3-564f-44ce-8114-a99431fa1dce",
  "roundId": "bd835435-6ea5-435a-8318-f21700df294d",
  "jobRequestId": "a22198c2-e3f5-4188-8f8e-bcf17e3c599f",
  "matchNo": 123456,
  "status": "AWAITING_CONFIRMATION",
  "confirmDueAt": "2026-12-24T06:00:00Z",
  "confirmedAt": null,
  "message": "강사가 기한까지 답하지 않으면 채용으로 확정돼요."
}
```

| `status` | 의미 |
| --- | --- |
| `PENDING` | 면접 진행 후 최초 보고 전 |
| `UNDECIDED` | 원장이 아직 결정하지 않음 |
| `AWAITING_CONFIRMATION` | 채용 보고 후 강사 확인 대기. 확인 기한은 기본 48시간 |
| `UNDER_REVIEW` | 이의 접수 후 운영자 확인 중 |
| `HIRED` / `NOT_HIRED` | 채용 확정 / 미채용 종료 |

`HIRING_CONFIRM_REQUEST` 알림은 매칭 ID로 결과 상세에 연결한다. 확인 대기라면 `confirmDueAt`과 `message`를 함께 표시한다. 화면에서 2일을 직접 계산하지 않는다. 기한은 `baton.matching.hiring-confirm-period`(기본 `P2D`), 결정 전 안내는 `baton.matching.hiring-reminder-delay`(기본 `P3D`)로 조절한다.

## 채용 확인과 이의 처리

### 강사 응답

`POST /api/v1/interviews/{id}/hiring-response`에서 해당 강사만 `CONFIRM`(확인) 또는 `DISPUTE`(이의)를 보낸다. [채용 결과](#채용-결과)의 공통 필드만 반환하며 원장 전용 `jobRequestId`는 포함하지 않는다.

```json
{ "answer": "DISPUTE" }
```

| 상황 | 결과와 공개 범위 |
| --- | --- |
| 기한 전 확인 | `HIRED`로 매칭을 닫고 유효한 양측 동의를 최대 7일 유지한다. |
| 기한 전 이의 | `UNDER_REVIEW`로 전환하고 양측 동의를 즉시 종료한다. 원장에게 이의 접수를 알린다. |
| 강사 정지·탈퇴로 응답 불가 | `UNDER_REVIEW`로 전환한다. 강사 이의가 없으면 `disputedAt`은 비어 있다. 제한 해제 뒤에도 운영자가 최종 결정한다. |
| 기한 정각부터 무응답(정상 계정) | 원래 확인 기한에 채용으로 확정한다. 정기 실행이 늦어도 조회에는 확정 결과가 보인다. 뒤늦은 이의는 `409`이며 확정은 유지한다. |
| 미채용·아직 결정 전 | 확인 대상이 아니므로 `409`다. |

같은 응답을 재전송해도 알림은 한 번만 만든다. 반대 응답이나 운영자 결정 이후의 이의는 거부한다. 채용 확정 후 학원을 제외하면 채용 기록은 보존하고 양측 동의만 종료한다. 제외를 해제해도 이전 동의로 상대 정보를 볼 수 없다.

### 운영자 처리

1. `GET /api/v1/admin/hiring-disputes?size=10`에서 미처리 건의 `id`, `matchNo`, `reportedAt`, `disputedAt`을 확인한다. 매칭 ID 오름차순이며 `cursor`와 `size`는 결과 목록과 같다. 조회는 처리 상태를 바꾸지 않는다.
2. 양측에 사실을 확인한 다음에만 `POST /api/v1/admin/hiring-disputes/{id}/resolve`로 결과를 제출한다. `id`는 매칭 ID다.

```json
{
  "bothChecked": true,
  "outcome": "NOT_HIRED",
  "grounds": "양측 모두 근무를 시작하지 않았다고 확인함"
}
```

3. `bothChecked`는 반드시 참이어야 한다. `outcome`은 `HIRED` 또는 `NOT_HIRED`, `grounds`는 공백만으로 작성할 수 없고 최대 1,000자다. 확인 방법과 결론을 기록하되 이름과 연락처는 적지 않는다.
4. 처리자·시각·근거·결론은 운영자 전용 이력에 남는다. 양측에는 결과만 알린다. 같은 운영자가 동일 결정을 반복하면 기존 결과를 돌려주고 다른 결정은 `409`다. 이미 끝난 모집과 동의는 복원하지 않는다.
