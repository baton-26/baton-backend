# 익명 구인 공고 게시판 API

[게시판 흐름](sequence/03-jobs/03-job-board.md) · [원장용 공고 관리](job-api.md)

## 공개 공고 조회

| 요청 | 반환 |
| --- | --- |
| `GET /api/v1/public-jobs` | 공개 번호가 큰 공고부터 `items`와 `nextCursor` |
| `GET /api/v1/public-jobs/{publicNo}` | 동일한 공개 조건과 역할을 적용한 한 건 |

주소에는 화면의 BT- 접두어를 뺀 숫자 공고 번호를 쓴다. 예를 들어 BT-1048은 `/api/v1/public-jobs/1048`이다. 관리용 공고 UUID, 학원명, 연락처, 주소, 자유 입력 제목·안내와 기타 과목명은 보내지 않는다. 게시판에서는 직접 지원하지 않는다.

- 모집 중이고 공개를 켰으며 서버 시각이 마감 전인 공고만 조회한다. 비공개·미존재·마감 공고의 상세는 모두 `404 RESOURCE_NOT_FOUND`다.
- 원장 계정이 활성이어야 한다. 기존 공개 공고는 학원 재검수 대기와 보완 요청 중에도 보인다. 미신청·반려 학원은 제외한다.
- 차단과 학원 제외 설정은 공개 공고의 목록, 상세, 필터 결과에 영향을 주지 않는다.
- 비회원·원장·운영자에게는 요약만 제공한다. 인증된 강사는 같은 응답에 `teaching`이 추가된다. 유효하지 않은 인증 정보는 기존 인증 오류로 처리한다. 로그인할 수단은 웹 접근 쿠키 또는 앱 Bearer다. 역할은 쿼리로 선택할 수 없다.
- 브라우저와 서버 렌더링에서 응답을 회원 간에 공유하거나 공개 캐시에 저장하지 않는다.

## 목록 검색

| 매개변수 | 권한과 의미 |
| --- | --- |
| `size`, `cursor` | 기본 10건, 1~50건. 다음 페이지는 같은 조건에 직전 `nextCursor`를 넣는다. 마지막은 `null`이다. |
| `districtId` | 시군구 코드. 관할 읍면동 공고를 모두 찾는다. |
| `subject` | 과목 코드 하나. 두 과목 이상인 공고는 해당 과목이 있으면 포함한다. |
| `workRegionId` | 강사 전용 읍면동 코드. 상위 시군구를 함께 지정하면 서로 일치해야 한다. |
| `grade`, `weekday` | 강사 전용 수강 대상 코드와 요일(월 1~일 7). 두 조건을 보내면 둘 다 만족해야 한다. |

강사 전용 필터를 다른 역할로 요청하면 `403 AUTH_FORBIDDEN`이다. 잘못된 코드, 범위와 지역 조합은 `400 REQUEST_INVALID`다. 과목·대상·급여 코드는 [공고 작성 규칙](job-api.md)과 같다.

## 응답 예시

강사가 `GET /api/v1/public-jobs?districtId=4719000000&subject=ART&weekday=2`로 조회한 예시다. 비회원과 원장에게는 `teaching` 필드 전체가 없다. 상세는 아래의 항목 하나를 그대로 반환한다.

```json
{
  "items": [
    {
      "publicNo": 1048,
      "daysLeft": 2,
      "districtId": "4719000000",
      "districtName": "구미시",
      "subjects": ["ART"],
      "workType": "REGULAR",
      "payUnit": "HOURLY",
      "payMin": 22000,
      "payMax": 30000,
      "teaching": {
        "workRegionId": "4719010100",
        "locality": "원평동",
        "grades": ["ELEM_HIGH", "ELEM_LOW"],
        "slots": [{"weekday": 2, "startMin": 900, "endMin": 1020}],
        "minCareerMonths": 0,
        "startOn": null,
        "startNegotiable": true
      }
    }
  ],
  "nextCursor": null
}
```

`daysLeft`는 한국 날짜 기준이다. 0은 오늘 마감이며 마감 시각에 도달하면 즉시 숨긴다. 시간표의 단위는 자정부터 센 분이다.
