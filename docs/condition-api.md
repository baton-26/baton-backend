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
