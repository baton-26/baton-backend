# 원장용 구인 공고 API

원장이 [본인 학원](academy-api.md)의 구인 조건을 저장하고 이어서 작성한다. 학원 인증을 신청하기 전에도 쓸 수 있다. 초안 저장으로 모집·추천·게시판 노출이 시작되지는 않는다.

[공통 인증·오류 규칙](convention/api-convention.md), [초안 저장](sequence/03-jobs/01-job-draft.md), [모집 관리](sequence/03-jobs/04-job-status.md)를 따른다. 웹은 로그인 쿠키와 변경 요청의 CSRF 헤더를, 앱은 Bearer 인증을 사용한다.

익명 공개 목록과 상세는 [공고 게시판 조회 API](job-board-api.md)에서 제공한다. 이 문서의 관리 경로는 소유 원장만 사용할 수 있다.

## 요청

기본 경로는 `/api/v1/job-requests`다. 주소에는 공고의 UUID인 `id`를 사용한다.

| 요청 | 입력과 결과 |
| --- | --- |
| `POST /job-requests` | `academyId` 필수. `details`를 생략하면 비어 있는 초안을 만든다. 201과 상세 응답 |
| `GET /job-requests` | 본인 학원의 모든 공고. `status`로 한 상태만 선택 가능. `size` 기본 10, 허용 범위 1~50. 다음 요청에 같은 필터와 `cursor`로 직전 응답의 `nextCursor` 전달 |
| `POST /job-requests/{id}/conditions/preview` | 모집 중·중지 공고의 `rowVersion`과 전체 `details`를 보내 [변경 영향](condition-api.md)을 조회한다. |
| `GET /job-requests/{id}` | 본인 공고의 현재 상태·양식·미입력 항목을 담은 상세 응답 |
| `PUT /job-requests/{id}/conditions` | 모집 중·중지 공고의 전체 양식과 [미리보기 확인값](condition-api.md)을 전달한다. 200과 최신 상세 응답 |
| `PUT /job-requests/{id}` | 초안만 가능. `rowVersion`과 `details` 필수. 양식 전체를 교체하고 200과 최신 상세 응답 |
| `DELETE /job-requests/{id}` | 본문에 `{"rowVersion":0}`처럼 마지막으로 읽은 버전을 보낸다. 초안과 하위 조건을 함께 삭제하고 204 반환 |
| `POST /job-requests/{id}/open` | 초안(`DRAFT`)에서 모집 시작(`OPEN`) |
| `POST /job-requests/{id}/pause` | 모집 중(`OPEN`)에서 중지(`PAUSED`) |
| `POST /job-requests/{id}/resume` | 중지(`PAUSED`)에서 재개(`OPEN`) |
| `POST /job-requests/{id}/close` | 모집 중·중지에서 종료(`CLOSED`). 재개 불가 |
| `PATCH /job-requests/{id}/visibility` | 모집 중·중지 공고의 게시판 공개 설정만 변경 |
| `PATCH /job-requests/{id}/deadline` | 모집 중·중지 공고의 마감 시각만 연장. 200과 최신 상세 응답 |

### 모집과 공개 설정

- 시작·중지·재개·종료의 본문은 `{"rowVersion":1}`이다. 공개 설정은 `{"rowVersion":1,"boardVisible":true}`로 보낸다. 성공하면 200과 최신 상세 응답을 받는다. 다음 요청에는 응답의 새 `rowVersion`을 쓴다.
- 시작·재개 시 학원 인증이 승인 상태여야 한다. `missingFields`에 남은 항목이 없어야 하며, 저장한 문구와 근무 지역도 다시 검사한다. 서버 시각이 마감과 같거나 늦으면 시작·재개할 수 없다. 재검수 중에도 중지하거나 종료할 수 있다.
- 게시판 공개 설정은 모집 상태와 별개다. 초안에서는 저장 양식으로 설정한다. 게시판 노출에는 공개 설정과 모집 중 상태가 모두 필요하다. 모집 시작·재개가 커밋되면 게시판 공개 여부와 관계없이 서버가 추천 대상자를 찾는다. 원장과 강사는 [익명 추천 조회 API](recommendation-api.md)로 결과를 확인한다. 모집 중지는 새 추천을 멈추며, 이미 보낸 추천은 기한까지 유지된다.
- 상태 또는 공개 설정이 실제로 바뀐 경우에만 `job_event`에 처리자·발생 시각·조건 버전을 남긴다. 최신 버전으로 같은 상태를 요청하면 이력과 버전은 그대로다. 이전 버전으로 요청하면 409로 거절한다.

### 마감과 연장

[모집 자동 중지](sequence/03-jobs/04b-job-auto-pause.md)는 마감에 도달한 모집 중 공고를 `PAUSED`로 바꾸고 원장의 서비스 내 알림을 저장한다. 다음 정기 작업까지 상태 표시가 늦어질 수 있다. 시작·재개 요청은 매번 서버 시각으로 마감을 검사한다.

마감을 연장할 때는 `PATCH /api/v1/job-requests/{id}/deadline`에 마지막으로 받은 버전과 새 마감 시각을 보낸다.

```json
{
  "rowVersion": 2,
  "closesAt": "2027-01-04T14:59:59Z"
}
```

1. 마감은 현재 시각과 기존 마감보다 모두 늦어야 한다. 한국 날짜 기준으로 고정 근무 시작일, 단기 근무 종료일을 넘길 수 없다. 초안은 전체 수정으로 마감을 정하고 종료한 공고는 연장할 수 없다.
2. 연장 후 모집 상태와 `conditionVersion`은 그대로다. 중지된 공고는 연장 응답의 최신 `rowVersion`으로 원장이 `POST /api/v1/job-requests/{id}/resume`을 요청해야 한다.
3. 자동 중지가 먼저 반영됐으면 기존 버전의 연장 요청은 409다. 공고를 다시 읽고 연장한다. 연장이 먼저 반영된 공고는 이전 마감으로 중지하지 않는다.

### 초안 작성 예시

`academyId`를 로그인한 원장의 학원 ID로 바꿔 보낸다. 입력하지 않은 필드는 비워 둘 수 있다.

```json
{
  "academyId": "2bcd3fe6-45ac-4547-8a6a-d0a3c9936823",
  "details": {
    "title": "중등 수학·과학 강사",
    "headcount": 2,
    "closesAt": "2027-01-04T14:59:59Z",
    "boardVisible": false,
    "dutyNote": "개념 및 심화 수업",
    "extraNote": "교재 제공",
    "conditions": {
      "subjects": ["MATH", "SCIENCE"],
      "otherSubjectName": null,
      "grades": ["M1", "M2"],
      "workType": "REGULAR",
      "workRegionId": "4719010100",
      "slots": [
        {"weekday": 1, "startMin": 900, "endMin": 1020},
        {"weekday": 1, "startMin": 1020, "endMin": 1200}
      ],
      "termType": "SHORT",
      "startOn": "2027-01-04",
      "startNegotiable": false,
      "endOn": "2027-02-01",
      "payUnit": "HOURLY",
      "payMin": 22000,
      "payMax": 30000,
      "minCareerMonths": 0,
      "extraDuties": ["MATERIALS", "STUDENT_COUNSEL"],
      "adjustments": {
        "teaching": "REQUIRED",
        "schedule": "REQUIRED",
        "term": "NEGOTIABLE",
        "pay": "NEGOTIABLE",
        "career": "REQUIRED",
        "duties": "REQUIRED"
      }
    }
  }
}
```

### 이어 쓰기와 삭제

- 상세 응답에는 `id`, `academyId`, `publicNo`, `status`, `details`, `conditionVersion`, `rowVersion`, `updatedAt`, `missingFields`가 들어 있다. `publicNo`는 처음 저장한 뒤 바뀌지 않는 숫자다. 최초 상태는 `DRAFT`다.
- `missingFields`는 `details.title`, `details.conditions.payMin` 같은 입력 경로 목록이다. 미입력 항목을 알려 주며 모집 자격은 이후 모집 시점에 검사한다.
- 기존 초안 목록은 `GET /api/v1/job-requests?status=DRAFT`로 조회한다. 상태를 생략하면 모집 중·중지·종료 공고도 포함된다. 목록의 `items`에는 `id`, `academyId`, `publicNo`, `title`, `status`, `boardVisible`, `closesAt`, `rowVersion`, `updatedAt`을 담는다. 다음 페이지가 없으면 `nextCursor`는 `null`이다.
- 수정할 때는 상세 응답의 `details`에서 바꿀 값만 고친 뒤 양식 전체와 `rowVersion`을 보낸다. **생략한 항목은 초기화된다.** 학원은 최초 저장 시 정한다. `boardVisible`은 기본값이 `false`이며 켜도 모집 전에는 노출되지 않는다.
- `rowVersion`은 동시 편집 감지용이다. 과목·대상·시간표만 바꿔도 새 값을 사용한다. `conditionVersion`은 1부터 시작해 `conditions`의 실제 내용이 달라질 때 증가한다. 제목·인원·마감·공개 설정·안내와 선택 순서만 바꾸면 그대로다.

## 입력 규칙

| 항목 | 저장 기준 |
| --- | --- |
| 문구 | 제목 60자, 담당 수업·필수 조건 1,000자, 추가 안내 500자, 기타 과목명 20자. 학원명·연락처·URL 등의 식별 문구를 검사한다. 문맥으로 드러나는 정보까지 모두 탐지하지는 못한다. |
| 과목 | `KOREAN`, `ENGLISH`, `MATH`, `SCIENCE`, `SOCIAL`, `ESSAY`, `MUSIC`, `ART`, `SPORTS`, `OTHER`. 기타 과목명은 `OTHER` 선택 시에만 입력한다. |
| 수강 대상 | 모든 과목에 같은 대상을 적용한다. `ELEM_LOW`(초1~3), `ELEM_HIGH`(초4~6), `M1`~`M3`, `H1`~`H3`, `ADULT`. 과목과 대상은 중복 없이 여러 개 선택한다. |
| 근무 | `REGULAR`, `PART_TIME`, `SPECIAL`, `SUBSTITUTE`. 인원은 양의 정수, 지역은 지원하는 읍·면·동의 10자리 코드다. |
| 시간표 | 최대 100개 구간. 요일 1(월)~7(일), 자정부터 분 단위로 `0 ≤ startMin < endMin ≤ 1440`. 인접은 허용하고 겹침은 거절한다. |
| 기간 | `LONG`, `SHORT`, `NEGOTIABLE`. 단기만 종료일이 필수다. 시작일이 있으면 종료일은 그 이후다. 마감일은 한국 날짜 기준으로 고정 시작일과 단기 근무 종료일을 넘길 수 없다. |
| 급여·경력 | `HOURLY`, `MONTHLY`, `PER_LESSON`. 금액은 양의 정수(원)이며 상한은 하한 이상이다. 최소 경력은 개월 단위로 0부터 입력한다. |
| 수업 외 업무 | `MATERIALS`, `STUDENT_COUNSEL`, `PARENT_COUNSEL`, `STUDY_MANAGEMENT`, `NONE`. 없음은 단독 선택한다. |
| 협의 여부 | 과목·학년, 일정, 기간, 급여, 경력, 수업 외 업무의 키는 작성 예시와 같다. 값은 `REQUIRED` 또는 `NEGOTIABLE`이다. |

## 프런트 연동

- 원장 구인 화면과 [강사 프로필](instructor-api.md)은 같은 수강 대상 구간을 사용한다. 초등 저학년(1~3학년)은 `ELEM_LOW`, 고학년(4~6학년)은 `ELEM_HIGH`로 보낸다. 두 구간을 함께 선택할 수 있다.
- 출시 전 저장한 초안·프로필의 개별 학년은 [프런트의 `normalizeAudiences`](https://github.com/baton-26/baton-frontend/blob/develop/components/job-options.ts#L41-L51)가 불러올 때 별도 확인 없이 해당 구간으로 변환하고 중복을 제거한다. 예를 들어 초1·초3·초5는 저학년과 고학년 두 항목이 된다.
- 화면에서 만 원 단위로 입력한 금액은 원 단위 정수로 변환해 보낸다.

## 오류 처리

| 응답 | 화면 동작 |
| --- | --- |
| 400 `REQUEST_INVALID` | `errors`가 있으면 `field` 경로에 표시한다. 예를 들어 `details.conditions.slots`는 근무 시간, `IDENTIFYING_TEXT`는 비공개 문구 위반이다. |
| 401 `AUTH_LOGIN_REQUIRED` 또는 `AUTH_ACCESS_EXPIRED` | 공통 로그인 복구 절차 적용 |
| 403 `AUTH_FORBIDDEN` | 원장 권한을 확인한다. |
| 404 `RESOURCE_NOT_FOUND` | 다른 원장의 학원·공고와 없는 대상은 구분하지 않는다. |
| 409 `STATE_CONFLICT` | 이전 버전이거나 현재 상태에서 허용되지 않는 요청이다. 입력을 보존하고 최신 상태를 다시 조회한다. |
| 409 `JOB_ACADEMY_NOT_APPROVED` | 학원 인증 승인 후 모집을 시작하거나 재개한다. |
| 409 `JOB_REQUIRED_FIELDS_MISSING` | `errors`의 `REQUIRED` 경로에 해당하는 항목을 모두 작성한다. |
| 409 `JOB_CLOSES_AT_PASSED` | 현재 시각보다 늦은 마감이 필요하다. |
| 409 `JOB_REQUEST_EXISTS` | 공고가 남은 학원은 삭제할 수 없다. 원장은 초안만 직접 삭제할 수 있다. |

## 채용 보고와 함께 모집 종료

원장은 [채용 결과](interview-api.md#채용-결과)의 `jobRequestId`로 `GET /api/v1/job-requests/{id}`를 조회한다. 모집 중·중지 공고의 종료를 직접 선택한 경우에만 채용 보고에 `closeJob: true`와 공고 상세의 `rowVersion`을 `jobVersion`으로 제출한다. 조건 버전인 `conditionVersion`은 사용하지 않는다.

별도 종료 요청 없이 채용 보고와 공고 종료를 함께 저장한다. 기존 모집 종료와 같은 상태·버전 검사를 거쳐 한 번만 `CLOSED` 이력을 추가한다. 다른 추천과 면접은 유지한다. 운영자 대리 보고, 미채용 결과, 강사 확인이나 이의 처리로는 모집 상태를 변경하지 않는다.
