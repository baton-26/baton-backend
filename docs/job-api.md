# 구인 공고 초안 API

원장이 [본인 학원](academy-api.md)의 구인 조건을 저장하고 이어서 작성한다. 학원 인증을 신청하기 전에도 쓸 수 있다. 초안 저장으로 모집·추천·게시판 노출이 시작되지는 않는다.

[공통 인증·오류 규칙](convention/api-convention.md)과 [초안 저장 시퀀스](sequence/03-jobs/01-job-draft.md)를 따른다. 웹은 로그인 쿠키와 변경 요청의 CSRF 헤더를, 앱은 Bearer 인증을 사용한다.

## 요청

기본 경로는 `/api/v1/job-requests`다. 주소에는 공고의 UUID인 `id`를 사용한다.

| 요청 | 입력과 결과 |
| --- | --- |
| `POST /job-requests` | `academyId` 필수. `details`를 생략하면 비어 있는 초안을 만든다. 201과 상세 응답 |
| `GET /job-requests` | 소유한 모든 학원의 초안. `size` 기본 10, 허용 범위 1~50. 다음 요청에 `cursor`로 직전 응답의 `nextCursor` 전달 |
| `GET /job-requests/{id}` | 저장한 양식과 미입력 항목을 담은 상세 응답 |
| `PUT /job-requests/{id}` | `rowVersion`과 `details` 필수. 양식 전체를 교체하고 200과 최신 상세 응답 |
| `DELETE /job-requests/{id}` | 본문에 `{"rowVersion":0}`처럼 마지막으로 읽은 버전을 보낸다. 초안과 하위 조건을 함께 삭제하고 204 반환 |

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

- 상세 응답에는 `id`, `academyId`, `publicNo`, `status`, `details`, `conditionVersion`, `rowVersion`, `updatedAt`, `missingFields`가 들어 있다. `publicNo`는 처음 저장한 뒤 바뀌지 않는 숫자다. 상태는 `DRAFT`다.
- `missingFields`는 `details.title`, `details.conditions.payMin` 같은 입력 경로 목록이다. 미입력 항목을 알려 주며 모집 자격은 이후 모집 시점에 검사한다.
- 목록의 `items`에는 `id`, `academyId`, `publicNo`, `title`, `status`, `rowVersion`, `updatedAt`만 담는다. 다음 페이지가 없으면 `nextCursor`는 `null`이다.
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
| 기간 | `LONG`, `SHORT`, `NEGOTIABLE`. 단기만 종료일이 필수다. 시작일이 있으면 종료일은 그 이후다. 시작일이 고정되면 한국 날짜 기준 마감일은 시작일 당일까지다. |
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
| 404 `RESOURCE_NOT_FOUND` | 다른 원장의 학원·공고와 없는 대상은 구분하지 않는다. 초안 상세 조회에서는 모집을 시작한 공고도 제외한다. |
| 409 `STATE_CONFLICT` | 이전 버전으로 수정·삭제하거나 초안 이외 상태를 변경하려 했다. 현재 입력을 보존하고 서버의 최신 상태를 다시 확인한다. |
| 409 `JOB_REQUEST_EXISTS` | 학원 삭제를 요청했을 때만 발생한다. 남은 초안을 확인하고 원장이 직접 삭제한다. |
