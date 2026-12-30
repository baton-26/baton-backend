# 익명 추천 조회와 응답 API

로그인한 원장과 강사 본인이 응답할 수 있는 추천을 확인한다. [공통 규칙](convention/api-convention.md)에 따라 웹은 로그인 쿠키, 앱은 Bearer 토큰을 보낸다. 사용자 ID나 역할은 입력하지 않는다.

| 요청 | 용도 |
| --- | --- |
| `GET /api/v1/recommendations` | 본인의 추천을 조건 순서로 조회한다. `size` 기본값은 10이며 1~50까지 허용한다. |
| `GET /api/v1/recommendations/{id}` | 목록에서 받은 매칭 UUID로 현재 회차의 상세 조건을 조회한다. |

- `id`는 매칭 UUID, `roundId`는 이번 추천의 UUID다. 재추천 시 매칭 ID와 표시 번호는 유지하고 회차 ID만 바뀐다.
- `matchNo`는 매칭마다 발급한 6자리 숫자다. 예시 번호 482131은 원장이 볼 때 강사 **TC-482131**, 강사가 볼 때 학원 **AC-482131**을 뜻한다. 식별 번호를 API 경로에 사용하지 않는다.
- `myIntent`는 본인의 응답이며 아직 고르지 않으면 `null`이다. 상대의 선택, 종료 사유, 학원·회원 ID, 이름, 연락처, 주소, 자유 입력 문구는 제공하지 않는다.
- 모집·구직 중지는 기존 추천을 닫지 않는다. 학원 제외로 종료됐거나, 차단·정지·탈퇴로 접근이 제한됐거나, 응답 기한이 지났다면 목록에서 빠진다. 조회가 추천 상태를 바꾸지는 않는다.

## 목록

`GET /api/v1/recommendations?size=10` 요청이 성공하면 200을 반환한다. 다음 페이지가 있으면 직전 응답의 `nextCursor`를 `cursor`로 그대로 전달한다. 비어 있는 목록은 `{"items":[],"nextCursor":null}`이다.

```json
{
  "items": [
    {
      "id": "5faf8cf3-564f-44ce-8114-a99431fa1dce",
      "roundId": "6d4947d4-71f1-4d46-9e19-758a8058f77d",
      "matchNo": 482131,
      "grade": "PAY_NEAR",
      "sentAt": "2026-12-21T13:00:00Z",
      "expiresAt": "2026-12-24T00:00:00Z",
      "myIntent": null,
      "workRegionId": "4719010100",
      "subjects": ["ART"],
      "grades": ["ELEM_HIGH", "ELEM_LOW"],
      "matched": ["TEACHING", "SCHEDULE", "REGION", "CAREER", "WORK_TYPE", "PERIOD", "DUTIES"],
      "adjustments": [{"field": "PAY", "reasons": ["PAY_WITHIN_TEN_PERCENT"]}]
    }
  ],
  "nextCursor": null
}
```

[추천 생성 순서](sequence/04-matching/01-recommendation-create.md)를 전체에 적용한 뒤 페이지를 나눈다. `EXACT`는 조건 일치, `PAY_NEAR`는 급여 근접, `CHECK_NEEDED`는 확인 필요다. 등급이 같으면 협의 항목 수, 중요도, 차이 크기, 회차 UUID 순으로 구분한다. 커서가 가리키던 회차가 종료돼도 당시 순위부터 이어서 읽는다.

## 상세

`GET /api/v1/recommendations/5faf8cf3-564f-44ce-8114-a99431fa1dce`의 200 응답 예시다. 공고의 시급 상한은 30,000원이고 강사는 32,500원을 원한다. 강사가 급여 조정에 동의했고 차이가 10% 이내여서 급여 근접으로 표시한다.

```json
{
  "summary": {
    "id": "5faf8cf3-564f-44ce-8114-a99431fa1dce",
    "roundId": "6d4947d4-71f1-4d46-9e19-758a8058f77d",
    "matchNo": 482131,
    "grade": "PAY_NEAR",
    "sentAt": "2026-12-21T13:00:00Z",
    "expiresAt": "2026-12-24T00:00:00Z",
    "myIntent": null,
    "workRegionId": "4719010100",
    "subjects": ["ART"],
    "grades": ["ELEM_HIGH", "ELEM_LOW"],
    "matched": ["TEACHING", "SCHEDULE", "REGION", "CAREER", "WORK_TYPE", "PERIOD", "DUTIES"],
    "adjustments": [{"field": "PAY", "reasons": ["PAY_WITHIN_TEN_PERCENT"]}]
  },
  "job": {
    "workType": "REGULAR",
    "payUnit": "HOURLY",
    "payMin": 22000,
    "payMax": 30000,
    "minCareerMonths": 0,
    "slots": [{"weekday": 2, "startMin": 900, "endMin": 1020}],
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
    "teaching": [{"subject": "ART", "grade": "ELEM_HIGH"},{"subject": "ART", "grade": "ELEM_LOW"}],
    "workTypes": ["REGULAR"],
    "minimumPay": 32500,
    "careerMonths": 12,
    "slots": [{"weekday": 2, "startMin": 840, "endMin": 1080}],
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
  "change": null
}
```

- `summary.matched`는 일치한 조건이고 `summary.adjustments`는 확인할 항목과 근거다. 수업 과목과 대상은 `TEACHING`으로 묶는다. `job.adjustments`와 `instructor.adjustments`는 각자의 필수·협의 설정이다.
- `job`과 `instructor`는 추천 시점의 익명 조건 사본에서 가져온다. `minimumPay`는 공고의 `payUnit`에 해당하는 희망액만 반환한다. 지역은 `workRegionId`로 읍·면·동까지만 표시한다.
- 날짜와 시간은 [API 규칙](convention/api-convention.md)을 따른다. 예시의 추천 시각은 한국 시간 22시다. 다음 날 오전 9시부터 서버가 정한 응답 기간을 적용하며 양쪽 모두 공고 마감까지만 응답할 수 있다. 화면에서는 `expiresAt`을 사용한다.

## 면접 희망·거절

`POST /api/v1/recommendations/{id}/respond`에서 경로의 `id`는 매칭 ID다. 본문에는 화면에서 확인한 회차 ID와 본인 선택만 보낸다. 쿠키로 요청하는 웹은 CSRF 헤더가 필요하다.

```json
{
  "roundId": "6d4947d4-71f1-4d46-9e19-758a8058f77d",
  "intent": "WANT"
}
```

성공하면 200으로 현재 상태를 반환한다.

```json
{
  "id": "5faf8cf3-564f-44ce-8114-a99431fa1dce",
  "roundId": "6d4947d4-71f1-4d46-9e19-758a8058f77d",
  "myIntent": "WANT",
  "state": "RESPONDING"
}
```

| 요청 | 결과 |
| --- | --- |
| 한쪽만 면접 희망(`WANT`) | `RESPONDING`으로 기다린다. 상대가 답하기 전이고 기한이 남아 있으면 거절로 바꿀 수 있다. |
| 양쪽 모두 희망 | `INTERVIEWING`으로 바뀌고 면접 일정 조율을 시작한다. 연락처는 계속 비공개다. |
| 거절(`DECLINE`) | 즉시 `CLOSED`로 끝난다. 상대에게는 일반 종료 사실만 알린다. |

같은 최신 회차에 같은 선택을 재전송하면 알림을 반복하지 않고 현재 상태를 반환한다. 기한 정각부터 새 응답은 받지 않는다. 이미 끝난 회차에 다른 선택을 제출하거나 이전 회차를 사용하면 409로 응답한다. 이 경우 목록을 새로 읽는다. [응답 처리 순서](sequence/04-matching/02-recommendation-response.md)를 참조한다.

## 조건 변경과 재응답

[조건 변경](condition-api.md) 뒤에도 추천할 수 있으면 기존 회차를 닫고 같은 매칭의 새 회차를 연다. 상세의 `change`는 일반 추천에서 null이다. 재응답 회차에서는 `changedSide`가 `OWNER` 또는 `INSTRUCTOR`이고 `before`, `after`에 변경한 쪽의 익명 조건이 들어 있다. 원장은 과목·대상·근무지와 `job`, 강사는 해당 급여 단위에 맞는 `instructor`만 표시한다.

강사의 희망 지역 전체나 다른 급여 단위의 금액은 표시하지 않는다. `regionsChanged`와 `payPreferencesChanged`는 강사가 해당 설정을 변경했는지 알려 준다. `acceptsWorkRegion`은 이 공고가 강사의 희망 근무지에 속하는지를 나타낸다. 이전과 이후 값은 `before`와 `after`에서 읽는다.

기존 응답 중 조건을 바꾼 사람의 면접 희망만 유지한다. 상대는 새 `roundId`로 다시 응답한다. 재응답 기한은 기본 48시간이며 최초 추천과 달리 변경 시각부터 계산한다. 조건이 맞지 않으면 양쪽에 종료를 안내한다.

## 기한 안내와 종료

- 서버는 응답 기한 정각부터 목록과 상세에서 해당 회차를 제외한다. 정기 점검을 기다리지 않고 응답 요청에서도 기한을 확인한다.
- 처음 정한 기간이 24시간을 넘으면 기한 하루 전부터 미응답자에게만 한 번 안내한다. 거절하면 상대에게, 무응답으로 끝나면 양측에 같은 종료 문구를 사용한다.
- [서버의 기한 점검](sequence/04-matching/03-response-expiry.md)은 기본 1분 간격이다. 종료 이력과 서비스 알림의 저장은 늦어질 수 있다. 화면에서 별도 만료 요청을 보낼 필요는 없다.

## 오류

| 상태 | 코드 | 예시 |
| --- | --- | --- |
| 400 | `REQUEST_INVALID` | 크기 범위 오류, 잘못된 UUID·응답 값, 본인의 회차가 아닌 커서 |
| 401 | `AUTH_LOGIN_REQUIRED`, `AUTH_ACCESS_EXPIRED` | 인증 필요 또는 접근 토큰 만료 |
| 403 | `AUTH_FORBIDDEN`, `ACCOUNT_SUSPENDED` | 운영자 역할로 개인 목록 요청 또는 계정 정지 |
| 404 | `RESOURCE_NOT_FOUND` | 존재하지 않거나 접근할 수 없는 추천 |
| 409 | `STATE_CONFLICT` | 기한 도달, 회차 변경 또는 종료 후 새로운 응답 |

다른 회원의 추천 상세에 접근하면 존재하지 않는 매칭과 같은 404를 반환한다.

```json
{
  "type": "about:blank",
  "title": "Not Found",
  "status": 404,
  "detail": "요청한 대상을 찾을 수 없습니다.",
  "instance": "/api/v1/recommendations/5faf8cf3-564f-44ce-8114-a99431fa1dce",
  "code": "RESOURCE_NOT_FOUND"
}
```
