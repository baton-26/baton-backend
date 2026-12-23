# 조건을 저장하기 전에 확인할 내용

| 대상 | 미리보기 경로 | 본문 |
| --- | --- | --- |
| 원장 | `POST /api/v1/job-requests/{id}/conditions/preview` | [공고 상세](job-api.md)의 `rowVersion`, 변경할 전체 `details` |
| 강사 | `POST /api/v1/instructors/me/profile/preview` | [프로필 저장](instructor-api.md)과 같은 `conditionVersion`, `updatedAt`, `preferences`, `intro`, `scheduleNote` |

원장은 본인 학원의 모집 중·중지 공고만 수정할 수 있다. 마감과 게시판 공개 여부는 전용 API에서 바꾼다. 강사는 로그인한 본인의 프로필만 변경한다. [인증과 공통 오류](convention/api-convention.md)를 적용한다.

## 미리보기 응답

`before`, `after`는 본인의 변경 전후 조건이다. `conditionVersion`과 공고의 `rowVersion` 또는 프로필의 `updatedAt`은 수정 전 값이다. 협의 여부를 포함한 추천 조건을 바꾸면 `changed`가 참이다. 단순 안내 수정 또는 순서만 달라진 입력에는 영향 대상이 없다.

예를 들어 추천 한 건에 다시 응답이 필요하고 면접 한 건이 유지된다면 응답의 `impact`는 다음과 같다.

```json
{
  "confirmation": "cbdb0291-5409-3f25-9190-7be3243a1260",
  "reconfirm": 1, "end": 0, "keep": 1, "cancel": 0,
  "targets": [
    {"matchNo": 351789, "action": "RECONFIRM", "expiresAt": "2027-01-03T04:00:00Z"},
    {"matchNo": 634578, "action": "KEEP", "expiresAt": null}
  ]
}
```

- `RECONFIRM`은 다시 응답할 추천, `END`는 새 조건에서 진행할 수 없는 추천이다. 예상 기한은 현재부터 기본 48시간이며 모집 마감까지로 제한한다.
- `KEEP`은 유지할 면접, `CANCEL`은 변경된 필수 조건 충돌로 취소할 면접이다. 시작한 면접과 종료된 매칭은 집계에서 제외한다.
- `confirmation`은 입력과 대상을 다시 확인하는 값이다. 상대의 응답이나 회원 식별자는 제공하지 않는다. 미리보기만으로는 조건, 매칭, 알림이 바뀌지 않는다.
- 잘못된 양식은 400, 권한이 없는 역할은 403, 다른 원장의 공고는 404, 오래된 버전 또는 변경할 수 없는 상태는 409로 응답한다.

## 미리보기 이후 저장

1. 원장은 `PUT /api/v1/job-requests/{id}/conditions`, 강사는 `PUT /api/v1/instructors/me/profile`에 앞서 보낸 본문과 `confirmation`을 최상위 필드로 함께 보낸다. 확인값은 응답의 `impact.confirmation`이다.
2. 공고의 중요 조건을 바꾸거나 강사 변경으로 진행 중인 건에 영향이 있으면 확인값이 필수다. 대상이 없는 프로필 저장과 안내만 바꾸는 요청에서는 생략해도 된다. 제출한 확인값은 대상이 사라져도 반드시 검사한다.
3. 서버는 대상과 결과를 다시 계산한다. 다른 수정안, 바뀐 회차 또는 일정, 오래된 확인값은 409 `STATE_CONFLICT`로 거절한다. 이때 최신 원본을 읽고 미리보기부터 다시 진행한다.
4. 성공하면 수정한 공고나 프로필을 돌려준다. 바뀐 중요 조건만 조건 버전과 변경 시각을 갱신하며, 공고 변경은 `job_event`에 전후 조건을 남긴다. 상세 비교와 재응답은 [추천 API](recommendation-api.md)를 따른다.

면접 일정이나 동의에 영향이 있는 변경은 면접 처리 연결 전까지 409로 막는다.
