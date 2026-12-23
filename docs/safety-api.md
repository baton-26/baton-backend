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
