# 강사 프로필과 구직 조건

기본 경로는 `/api/v1/instructors/me`다. 모든 기능은 로그인한 강사 본인에게만 열려 있다. 회원 번호를 입력하지 않는다. [웹 쿠키와 앱 인증, 오류 형식](convention/api-convention.md)을 따른다.

| 요청 | 사용 방법 |
|---|---|
| `GET /profile` | 현재 프로필을 읽는다. 최초 저장 전에는 버전 0, 수정 시각 null, 구직 중지로 응답한다. |
| `POST /profile/preview` | 저장할 양식으로 [조건 변경 영향](condition-api.md)을 확인한다. 최초 조회로 프로필이 생기지 않는다. |
| `PUT /profile` | 희망 조건 전체와 소개, 일정 메모를 교체한다. 진행 중인 건에 영향이 있으면 미리보기의 `impact.confirmation`을 `confirmation`에 담는다. |
| `PUT /search-status` | `conditionVersion`, `updatedAt`, `searchStatus`를 보낸다. 시작은 SEARCHING, 중지는 PAUSED다. |
| `GET /excluded-academies` | 본인이 제외한 학원만 조회한다. `cursor`와 `size`를 지원한다. |
| `POST /excluded-academies` | `academyName`, 시군구 코드 `regionId`, 선택 입력 `phone`을 보낸다. 결과는 등록한 항목 하나다. |
| `DELETE /excluded-academies/{id}` | 본인이 등록한 제외 항목만 지운다. |

## 저장 예시

```json
{
  "conditionVersion": 0,
  "updatedAt": null,
  "intro": "중등 개념부터 고등 심화까지 지도합니다.",
  "scheduleNote": "수요일 시작 시간 협의 가능",
  "preferences": {
    "teaching": [
      {"subjectCode": "MATH", "gradeCode": "H2"},
      {"subjectCode": "ENGLISH", "gradeCode": "M1"}
    ],
    "careerMonths": 42,
    "regions": ["4719000000"],
    "slots": [{"weekday": 3, "startMin": 900, "endMin": 1200}],
    "workTypes": ["REGULAR"],
    "termType": "LONG",
    "availableFrom": null,
    "startNegotiable": true,
    "availableUntil": null,
    "minHourlyPay": 25000,
    "minMonthlyPay": null,
    "minLessonPay": null,
    "extraDuties": ["MATERIALS"],
    "otherSubjectName": null,
    "adjustments": {
      "teaching": "REQUIRED",
      "region": "REQUIRED",
      "schedule": "NEGOTIABLE",
      "pay": "REQUIRED",
      "duties": "NEGOTIABLE"
    }
  }
}
```

## 프런트에서 변환할 값

- 과목은 국어·영어·수학·과학·사회·논술·음악·미술·체육·기타 순으로 KOREAN, ENGLISH, MATH, SCIENCE, SOCIAL, ESSAY, MUSIC, ART, SPORTS, OTHER다. 기타 과목은 `otherSubjectName` 한 개를 쓰고 대상별로 쌍을 만든다.
- 담당 대상은 ELEM_LOW, ELEM_HIGH, M1~M3, H1~H3, ADULT다. 강의 형태는 REGULAR, PART_TIME, SPECIAL, SUBSTITUTE, NEGOTIABLE다. 근무 기간은 LONG, SHORT, NEGOTIABLE다. 종료일은 단기만 선택 입력한다.
- 교재 연구·학생 상담·학부모 상담·학습 관리·없음은 MATERIALS, STUDENT_COUNSEL, PARENT_COUNSEL, STUDY_MANAGEMENT, NONE이다. NONE은 단독으로만 사용한다.
- 경력은 개월, 최소 금액은 원 단위 정수다. UI에서 만 원으로 받은 값은 원으로 변환한다. 요일은 월요일 1부터 일요일 7까지, 시각은 자정부터의 분이다. 인접한 시간은 허용하고 겹친 구간은 거부한다.
- 제외 등록에는 이름과 **시군구**가 필요하다. 현재 프런트의 이름·번호 입력에 지역 선택을 추가해야 한다. 신규 프로필 이전에 학원을 제외했다면 프로필을 다시 읽어 최신 버전과 시각을 사용한다. 웹에서 등록 전에 기존 추천과 예정 면접 종료 정책을 안내한다.

## 구직 시작과 버전

구직 시작에는 과목과 대상, 경력(신입은 0), 가능 지역과 시간, 수업 형태, 희망 기간, 시작일 또는 협의, 한 가지 이상 급여, 다섯 조건의 협의 여부가 필요하다. 기한이 지난 단기 조건은 구직 시작과 신규 추천을 차단한다. 구직 중에는 필수 조건을 비울 수 없다. 이력서와 문자 인증은 요구하지 않는다. 경력은 본인 입력으로 `careerVerified=false`다.

수정할 때 조회 결과의 `conditionVersion`과 `updatedAt`을 그대로 보낸다. 둘 중 하나가 달라지면 409가 반환된다. 조건 변경 시에만 조건 버전을 올리고, 소개와 일정 메모 수정은 버전을 유지한다. 두 메모와 기타 과목명에서 연락처, URL, 학원명 등 식별 가능한 패턴을 검사한다. 문맥만으로 드러나는 신원까지 자동으로 판단할 수는 없다.

## 후속 연결

구직 시작과 희망 조건 변경이 커밋되면 서버가 새 후보를 찾는다. [익명 추천 조회](recommendation-api.md)는 회차가 생성될 때 저장해 둔 조건을 사용한다. 강사가 학원을 제외하거나 학원 정보가 달라져 제외 기준을 충족하면 응답 대기 중인 추천과 일정 조율 중인 면접도 같은 트랜잭션에서 종료한다. 일반 게시판에는 제외 필터를 적용하지 않는다. 진행 중인 추천은 [조건 저장 규칙](condition-api.md)에 따라 새 회차를 만들거나 종료한다.
