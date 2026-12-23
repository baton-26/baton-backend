# 회원 보호 API

[API 공통 규칙](convention/api-convention.md) · [처리 순서](sequence/07-safety/01-account-block.md)

기본 경로는 `/api/v1`이다. 인증한 원장과 강사만 개인 차단과 신고를 사용할 수 있다. 다른 사람의 매칭이나 차단 번호는 존재 여부와 관계없이 404를 반환한다.

## 회원 차단

| 요청 | 입력 | 성공 |
| --- | --- | --- |
| GET `/blocks/preview` | 쿼리 `caseId` | 200 · 종료할 추천 수 `recommendations`, 취소할 면접 수 `interviews` |
| POST `/blocks` | `{"caseId":"매칭 UUID"}` | 200 · `blockId`, `startedAt`. 중복 등록도 같은 결과 |
| GET `/blocks` | 선택 쿼리 `cursor`(차단 UUID), `size`(기본 10, 1~50) | 200 · 본인이 건 차단만 최신순으로 `items`와 `nextCursor` 반환 |
| DELETE `/blocks/{blockId}` | 등록·목록 응답의 차단 UUID | 204 · 해제한 번호 재요청도 성공 |

학원 제외는 강사가 학원을 지정한다. 회원 차단은 매칭에서 만난 상대 계정에 적용하므로 한 원장이 여러 학원을 운영해도 모두 해당한다. 두 방식 모두 익명 게시판에는 영향을 주지 않는다.

미리보기 뒤 새로 성사된 면접도 저장 시 다시 확인한다. 이미 시작한 면접과 채용 결과를 유지하고 양측 정보 열람은 종료한다. 해제하면 다른 제한이 없는 경우 일반 추천 규칙을 적용한다. 과거 추천·면접·동의는 되살리지 않는다.

## [신고 접수](sequence/07-safety/02-abuse-report.md)

`POST /reports`에 다음 JSON을 보낸다. 실제 요청에서는 화면의 매칭과 회차 UUID를 사용한다.

```json
{
  "requestId": "59ca44eb-7e0c-454e-a200-f88144734242",
  "caseId": "42d95478-9222-4d3f-b7bd-404cf4d0132f",
  "roundId": "bd835435-6ea5-435a-8318-f21700df294d",
  "category": "JOB_CONTENT",
  "reportType": "FALSE_JOB",
  "reason": "제시된 급여 조건이 다릅니다."
}
```

- `category`는 강사의 공고 신고 `JOB_CONTENT`, 원장의 프로필 신고 `PROFILE_CONTENT`, 상대 행위 신고 `OTHER` 중 하나다.
- `reportType`은 허위 구인 `FALSE_JOB`(강사만), 허위 프로필 `FALSE_PROFILE`(원장만), 면접 불참 `NO_SHOW`, 욕설·괴롭힘·성희롱 `HARASSMENT`, 개인정보 오용 `PRIVACY_MISUSE`, 광고·스팸·부정 이용 `SPAM_FRAUD`, 기타 `OTHER` 중 하나다.
- `reason`은 공백을 제외한 내용이 있어야 하며 최대 2,000자다. 대상 ID, 사본, 첨부는 받지 않는다. 잘못된 형식은 400, 다른 매칭의 회차는 404다.
- 신고마다 새 `requestId`를 생성하고 실패 후 재시도에는 같은 값을 사용한다. 성공하면 200과 `{"reportNo":"RPT-2026-0001"}`을 반환한다. 같은 회원의 같은 요청은 최초 번호를 반환하고 내용이 다르면 409다.
- 신고만으로 상대에게 알리거나 매칭을 취소하지 않는다. 필요한 경우 차단을 별도로 요청한다.
