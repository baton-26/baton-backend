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

## [운영자 검토와 조치](sequence/07-safety/03-sanction-review.md)

신고자는 `GET /reports/{reportNo}`로 본인 신고의 접수 번호·상태와 전달용 답변만 조회한다. 번호에는 `RPT-`를 포함한다. 아래 경로는 모두 운영자 전용이다. 목록과 상세의 `id`는 신고 UUID다. 운영자 상세에만 [매칭 상세](operator-api.md#매칭과-면접)로 이동할 `caseId`가 추가된다. 신고자 답변에는 포함하지 않는다.

| 요청 | 입력과 결과 |
| --- | --- |
| GET `/admin/reports` | `status`는 NEW(기본), REVIEWING, RESOLVED. 선택 쿼리 `cursor`, `size`. 접수 순 목록 |
| GET `/admin/reports/{id}` | 신고 사유, 익명 사본, 매칭 진행 이력, 담당자, 버전, 결정과 제재 내역. 열람 감사 기록을 남긴다 |
| POST `/admin/reports/{id}/review` | `{"version":0}`. 최초 한 명이 담당자로 배정된다 |
| POST `/admin/reports/{id}/resolve` | 최신 `version`, `action`, 근거 `resolution`, 공개 답변 `reporterReply`, 선택 메모 `internalNote`. 담당자만 결정한다 |
| POST `/admin/reports/{id}/revoke` | `{"reason":"조기 해제 근거"}`. 이 신고에 따른 유효한 정지만 해제하고 204를 반환한다 |

검토·결정은 성공하면 200과 `id`, `status`, 새 `version`을 반환한다. 사유·근거·답변·메모는 항목당 1~2,000자다. 담당자나 권한 불일치는 403, 버전·상태 충돌은 409다.

| 조치 | 적용 |
| --- | --- |
| `NONE` / `NOTICE` | 조치 없음 / 주의 안내. 제재 기록 없음 |
| `WARNING` | 경고 이력만 보존 |
| `SUSPEND_7` / `SUSPEND_30` / `SUSPEND_INDEFINITE` | 7일 / 30일 / 무기한 정지. 첫 위반부터 선택 가능 |

정지 시 원장의 모든 모집 중 공고와 강사의 구직을 중지한다. 매칭 상대에게는 일반 종료·취소만 알린다. 유효한 다른 정지가 있으면 한 건을 조기 해제해도 이용할 수 없다. 모든 정지가 끝나도 기존 동의와 매칭은 복구하지 않는다. 만료 시각부터 다음 인증에서 정상 상태로 복원한다. 이미 탈퇴한 대상은 검토 결과만 남긴다.

[채용 확인](sequence/05-interviews/09b-hiring-confirm.md) 중 강사가 응답할 수 없게 되면 무응답 확정 대신 운영자 확인 대상으로 보낸다. 실제 이의가 없으면 `disputedAt`은 비어 있다.

## [회원 탈퇴](sequence/07-safety/04-account-withdrawal.md)

소셜 로그인은 [소셜 탈퇴 절차](social-login-api.md#5-소셜-회원-탈퇴)를 따른다. 같은 기기에서 본인의 소셜 계정으로 다시 인증하고 최종 확인한 경우에만 아래의 공통 종료 처리를 실행한다. 바톤 탈퇴를 확정한 뒤 외부 연결 해제 결과를 별도로 안내한다.

원장·강사의 이메일 로그인에서 `POST /accounts/me/withdraw`를 호출한다. JSON 본문은 `{"password":"현재 비밀번호","confirmed":true}`다. 사용자 ID는 받지 않는다. 웹은 인증 쿠키와 CSRF 헤더를 함께 보내고 앱은 기존 Bearer 토큰을 보낸다.

- 성공은 204다. 웹에서는 인증 쿠키 두 개를 지우고 앱에서는 보관하던 토큰을 삭제한다. 현재 기기의 Redis 기록은 DB 커밋 뒤 정리한다. 삭제에 실패해도 현재 기기와 다른 기기 모두 접근·재발급할 수 없다.
- 확인 누락·추가 필드는 400, 잘못된 비밀번호는 401, 운영자와 정지 중인 계정은 403이다. 로그인과 같은 비밀번호 실패 제한을 적용한다. 인증 전에 Redis가 응답하지 않으면 503이며 탈퇴도 저장하지 않는다.
- 원장의 모집 중·중지 공고를 종료하고 강사의 구직을 중지한다. 대기 추천과 시작 전 면접을 종료하며 상대에게는 일반 종료·취소로 알린다. 양측 공개 동의는 채용된 건에서도 종료한다.
- 탈퇴가 확정되면 같은 기기의 재요청도 인증 단계에서 거절한다. 이미 진행한 면접·채용 결과·신고·제재·감사를 보존한다. 개인정보 보관과 파기 시점은 별도로 정한다.
