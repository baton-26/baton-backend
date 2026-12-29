# 운영자 공고·매칭 API

경로는 `/api/v1` 아래다. `/admin`은 로그인한 운영자만 사용할 수 있다. 미인증은 401, 역할 불일치는 403, 잘못된 검색 조건은 400, 볼 수 없는 상세는 404다. 상세 열람은 `VIEW_PRIVATE`로 감사한다.

목록은 `items`와 `nextCursor`로 응답한다. `size`는 기본 10, 허용 범위는 1~50이다. 같은 검색 조건에서 마지막으로 받은 `nextCursor`를 `cursor`로 넘긴다. 값이 null이면 마지막 페이지다. 경로의 ID는 UUID이며 화면에 표시할 번호와 구분한다.

## 운영 홈

[통합 업무 현황](operator-work-items-api.md)에서 검수·추천 대기·일정 지연·채용 이의·신고·이메일 발송 실패의 검색 조건과 전체·긴급 건수, 이동 대상을 확인한다.

## 모집 공고

| 요청 | 용도 |
| --- | --- |
| `GET /admin/job-requests` | 마감 시각 전 모집 중인 공고 전체. 게시판 공개 여부와 무관하다. `publicNo`로 공고 번호를 정확히 검색하고 `status`로 아래 상태를 거른다 |
| `GET /admin/job-requests/{id}` | 해당 공고의 요약, 현재 조건과 이력을 읽는다 |

| status | 기준 |
| --- | --- |
| `WAITING` | 승인된 학원이고 진행 중인 추천이 0건이다. 아직 추천한 적 없는 공고도 포함한다 |
| `IN_PROGRESS` | 승인된 학원이고 진행 중인 추천이 있다 |
| `ON_HOLD` | 학원의 현재 검수 상태가 승인 이외다. 진행 수와 관계없이 추천을 보류한다 |

- 요약에는 `id`, `publicNo`, `workRegionId`, `workType`, `subjects`, `grades`, `payUnit`, `payMin`, `payMax`, `closesAt`, `status`, `activeCount`, `totalCount`, `waitingSince`가 있다. 목록은 공고 UUID 오름차순이다.
- `activeCount`는 응답 대기·일정 조율·일정 확정을 센다. 면접 진행을 기록한 뒤에는 채용 결과 입력 전에도 제외한다. `totalCount`는 지난 매칭을 포함한 공고와 강사의 조합 수다. 둘 다 지금 추천 가능한 후보 수를 뜻하지 않는다.
- `waitingSince`는 대기 상태에서만 제공한다. 마지막 모집 시작·재개, 학원 승인, 마지막 자리 해제 중 가장 늦은 시각이다.
- 상세는 위 `summary`와 `conditionVersion`, `slots`, `termType`, `startOn`, `startNegotiable`, `endOn`, `minCareerMonths`, `extraDuties`, `adjustments`, 최근 공고 이력 `history`(최대 50건의 `type`, `occurredAt`)를 제공한다. 공고의 자유 입력 문구, 학원명, 연락처, 주소, 학원과 회원 ID는 제외한다.
- 조회로 추천을 만들거나 상태를 바꾸지 않는다. [공고 운영 흐름](sequence/03-jobs/05-operator-job-note.md)과 [추천 생성](sequence/04-matching/01-recommendation-create.md)을 참고한다.

## 매칭과 면접

| 요청 | 용도 |
| --- | --- |
| `GET /admin/matches` | 매칭 UUID 오름차순으로 조회한다. `jobRequestId`, `publicNo`, `matchNo`(6자리 정수), `stage`, `delayed`, `past`를 조합해 검색한다 |
| `GET /admin/matches/{id}` | 매칭 요약, 조율 중인 현재 회차의 시간 후보 `slots`, 최근 진행 이력 `history` 최대 50건을 읽는다 |

공고가 닫혀도 매칭은 조회할 수 있다. 운영자 [신고 상세](safety-api.md)에서 받은 `caseId`는 위 매칭 경로의 `id`로 쓴다. 원장과 강사의 개별 응답, 계정 ID, 면접 장소와 상세 이력 JSON은 조회하지 않는다.

- 목록의 한 건과 상세의 `summary`는 `id`, `jobRequestId`, `publicNo`, `matchNo`, `roundNo`, `stage`, `scheduleVersion`, `slotId`, `startAt`, `endAt`, `heldStatus`, `hiringOutcome`, `waitingSince`, `delayed`, `past`, `canRecordAttendance`, `canReportHiring`, `recording`을 제공한다.
- 단계는 응답 중 `RESPONDING`, 조율 중 `SCHEDULING`, 일정 확정 `CONFIRMED`, 진행 후 채용 결과 처리 `HIRING`, 종료 `CLOSED`다. 재추천 시 직전 면접의 후보는 사용하지 않는다.
- `delayed=true`는 조율 중이고 현재 회차에서 다음 행동을 24시간 이상 기다린 경우다. 양측 희망, 시간 제안·선택, 다른 시간 요청, 후보 만료, 재조율과 미진행 후 재조율을 기준으로 한다. 조율 외에는 `waitingSince`가 null이다. 조회나 메모는 제외한다.
- `past=true`는 확정된 현재 후보의 예정 종료 시각이 지난 경우로 정각부터 포함한다. 취소된 면접을 포함하지 않는다. 이미 기록한 면접도 검색되므로 아래 두 필드를 확인한다.

| recording | 가능한 대리 처리 |
| --- | --- |
| `ATTENDANCE` | `canRecordAttendance=true`일 때 [진행 여부](interview-api.md#면접-진행-여부)에 `id`와 최신 `scheduleVersion`, `slotId`를 사용한다 |
| `HIRING`, `FINAL_DECISION` | `canReportHiring=true`일 때 [채용 결과](interview-api.md#채용-결과)를 처음 보고하거나 결정 전에서 최종 결과로 변경한다 |
| `BEFORE_END`, `NOT_CONFIRMED`, `REPORTED`, `UNDER_REVIEW`, `CLOSED` | 종료 시각 전, 미확정, 보고 완료, 이의 검토 중, 매칭 종료로 일반 대리 입력이 불가능하다 |

조회는 저장 자격을 보장하지 않는다. 기존 저장 API에서 최신 일정과 상태를 검증하고 409이면 상세를 다시 읽는다.

## 운영 안내와 내부 메모

| 요청 | 권한과 결과 |
| --- | --- |
| `POST /admin/notices` | 운영자. 공고 소유 원장 또는 진행 중인 매칭 양쪽에 서비스 내 알림을 만든다 |
| `POST /admin/internal-memos` | 운영자. 운영자 전용 이력에만 기록한다. 어떤 알림도 만들지 않는다 |
| `GET /operator-notices` | 원장·강사. `jobRequestId` 또는 `caseId` 중 하나로 본인이 받은 안내만 조회한다 |

### 작성

웹에서는 접근 쿠키와 CSRF 헤더를, 앱에서는 Bearer 인증을 사용한다. 두 POST 경로의 본문 형식은 같다. `jobRequestId`와 `caseId` 중 정확히 하나만 지정한다. 작성자, 수신자와 공개 범위는 서버가 결정한다.

```json
{
  "requestId": "c4158a0a-0bba-433a-b522-1982df510080",
  "caseId": "d12248ce-5ff8-4601-a04d-556a112ae6a6",
  "message": "새로 제시된 면접 시간을 확인해 주세요."
}
```

- `requestId`는 새 작성마다 발급하는 UUID다. 통신 오류 후 재시도할 때 **같은 요청 ID와 같은 본문**을 보낸다. 운영자별로 같은 종류·대상·내용이면 첫 결과를 반환하고 하나라도 다르면 409다.
- `message`는 빈 값과 공백만 있는 값을 허용하지 않는다. 최대 1,000자이며 꺾쇠와 불필요한 제어 문자를 거절한다. 안내는 공고의 학원명·연락처 차단 규칙을 함께 적용한다. 자유 입력만으로 모든 개인정보를 판별할 수 없으므로 이름과 연락처를 적지 말고 일반 텍스트로 표시한다.
- 새 공고 기록은 마감 전 모집 중인 공고에만 남긴다. 공고 안내는 학원 재검수 중에도 활성 원장에게 보낼 수 있다. 매칭 안내는 현재 양측의 자격과 학원 승인, 차단·제외·제재, 매칭 종료를 확인한다. 수신 자격이 맞지 않으면 409다. 종료 매칭에도 내부 메모는 남길 수 있다.
- 성공 시 201과 `{"id":"74bacdb0-8149-47e5-9398-42afab44e61b","occurredAt":"2026-12-28T06:00:00Z"}`를 반환한다. 운영자 공고·매칭 상세의 최근 이력에서 `type`이 `OPERATOR_NOTICE` 또는 `INTERNAL_MEMO`인 경우에만 `message`를 제공한다. 원본 JSON과 수신자 목록은 제외한다.
- 진행 이력, 감사 기록과 수신자별 알림은 한 트랜잭션으로 저장한다. 안내는 이메일·푸시 발송 대기를 만들지 않는다. 안내와 메모로 추천 인원, 조율 시각, 회원 응답이나 조건이 바뀌지 않는다.

### 회원 안내 조회

[알림 읽음 결과](notification-api.md)의 `JOB_NOTICES`는 `resourceId`를 `jobRequestId`로, `MATCH_NOTICES`는 `caseId`로 넘긴다. 예를 들어 `GET /api/v1/operator-notices?caseId=d12248ce-5ff8-4601-a04d-556a112ae6a6&size=10`으로 조회한다.

```json
{
  "items": [
    {
      "id": "74bacdb0-8149-47e5-9398-42afab44e61b",
      "jobRequestId": null,
      "caseId": "d12248ce-5ff8-4601-a04d-556a112ae6a6",
      "message": "새로 제시된 면접 시간을 확인해 주세요.",
      "occurredAt": "2026-12-28T06:00:00Z"
    }
  ],
  "nextCursor": null
}
```

작성 시각과 이력 UUID 내림차순이다. 공고는 현재 소유 원장만, 매칭은 현재 소유권·학원 승인·상호 차단·학원 제외·제재 등을 확인한 당사자만 접근한다. 실제 수신자로 기록된 안내만 포함한다. 다른 회원의 대상과 접근할 수 없는 대상은 404다. 조회만으로 읽음 처리하지 않는다.

## 공고별 익명 후보와 조건 비교

| 요청 | 운영자 화면에서 사용할 값 |
| --- | --- |
| `GET /admin/job-requests/{id}/candidates` | `items`와 `nextCursor`. 공고와 과목·수강 대상 조합이 겹치는 구직자를 조회한다. |
| `GET /admin/job-requests/{id}/candidates/{candidateId}` | `summary`와 익명 공고 조건 `offer`, 강사 희망 조건 `preference`. 양쪽의 `adjustments`에서 협의 가능 항목을 확인한다. |

- 목록 항목과 상세의 `summary`는 `candidateId`, `alias`, `careerMonths`, `jobVersion`, `instructorVersion`, `recommendable`, `grade`, `differences`, `expectedExpiresAt`을 제공한다. `differences`의 각 항목은 차이 코드 `reason`과 추천을 막는지 나타내는 `blocking`이다.
- 일치하면 `EXACT`, 급여만 10% 이내 차이가 나고 협의가 가능하면 `PAY_NEAR`, 나머지 조율 가능한 조합은 `CHECK_NEEDED`다. 필수 충돌이 있으면 `recommendable=false`이며 등급과 예상 응답 기한은 null이다. 기한은 조회 시각 기준 예상치로 야간 발송 시간과 공고 마감을 반영한다.
- 승인·모집 자격을 잃은 공고는 404다. 차단·제외·정지, 진행 중인 조합, 재추천 제한 대상은 후보에서 빠진다. 이미 자동 추천 인원이 찬 공고도 비교할 수 있다. 조회는 감사 기록을 남기며 추천이나 알림을 생성하지 않는다.
- `candidateId`와 `alias`는 회원 번호와 무관하고 목록을 갱신하면 달라진다. 목록에서 발급한 임시 번호는 해당 운영자·공고에서 15분간 유효하다. 상세에서 후보가 사라지거나 번호가 만료되면 404다. 만료된 커서는 400이므로 첫 페이지부터 다시 읽는다. Redis에 접근할 수 없으면 503이다.

## 운영자 직접 추천

`POST /admin/job-requests/{id}/recommendations`에 목록 또는 상세에서 비교한 값을 보낸다.

```json
{
  "candidateId": "8a8bd42f-fe46-4bd7-b3ee-3452af9f5adc",
  "jobVersion": 2,
  "instructorVersion": 3,
  "requestId": "e844cfef-ef04-4c0e-b67a-d45e4acc0a2e"
}
```

성공하면 201과 실제 저장된 회차의 정보를 돌려준다.

```json
{
  "caseId": "57d36f95-f702-4e5e-bd84-dbeef1b66261",
  "matchNo": 482131,
  "roundId": "794e6fac-d0af-464e-baab-760baff25570",
  "roundNo": 1,
  "expiresAt": "2026-12-31T04:00:00Z"
}
```

- 새 전송마다 `requestId`를 발급한다. 응답을 받지 못했으면 같은 운영자가 같은 공고·본문으로 재시도한다. 임시 번호가 만료되거나 다음 회차가 열려도 최초 응답을 반환한다. 같은 요청 번호로 다른 내용을 보내면 409다.
- 자동 추천의 인원 기준만 적용하지 않는다. 저장 직전에 조건 버전, 필수 조건, 차단·제외·정지, 자격, 재추천 제한을 다시 확인한다. 조건이 바뀌거나 다른 추천이 먼저 진행됐으면 409다. 목록에서 새로 비교한 다음 새 요청 번호로 보낸다.
- 필수 값 누락이나 1 미만 버전은 400, 유효하지 않은 임시 번호는 404다. 운영자 전송 근거와 감사 기록, 회차와 양쪽 알림은 함께 저장한다. 회원에게는 일반 익명 추천으로 보인다.
