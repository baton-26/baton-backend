# 운영자 공고·매칭 API

경로는 `/api/v1` 아래다. `/admin`은 로그인한 운영자만 사용할 수 있다. 미인증은 401, 역할 불일치는 403, 잘못된 검색 조건은 400, 볼 수 없는 상세는 404다. 상세 열람은 `VIEW_PRIVATE`로 감사한다.

목록은 `items`와 `nextCursor`로 응답한다. `size`는 기본 10, 허용 범위는 1~50이다. 같은 검색 조건에서 마지막으로 받은 `nextCursor`를 `cursor`로 넘긴다. 값이 null이면 마지막 페이지다. 경로의 ID는 UUID이며 화면에 표시할 번호와 구분한다.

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
