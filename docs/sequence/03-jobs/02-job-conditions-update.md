# 구인 조건 수정

[시퀀스 문서 목차](../README.md)

원장이 구인 조건을 수정하고, 중요 조건이 바뀌었으면 새 조건 버전을 저장해 진행 중인 추천과 예정 면접에 반영하는 과정입니다.

<!-- rendered-sequence -->
![구인 조건 수정](./images/02-job-conditions-update.svg)

[그림 크게 보기](./images/02-job-conditions-update.svg)

> 그림의 조건 버전은 수정 충돌 검사용 `rowVersion`에 해당합니다. 영향 건수와 결과는 미리보기에서 받고, 저장 시에는 최신 공고를 받습니다.

1. 원장은 급여·요일별 반복 시간·근무 기간·수강 대상 등 구인 조건을 수정합니다. 화면에서 읽었던 공고의 `rowVersion`과 전체 양식으로 [미리보기](../../condition-api.md)를 요청합니다. 모집 중·중지 공고의 중요 조건을 바꿀 때에는 저장 전에 변경 전·후, 다시 묻게 될 강사 수와 새 응답 기한, 취소되는 면접과 유지되는 면접을 확인받습니다.
2. 백엔드는 소유 권한과 수정 가능한 상태를 확인합니다. 다른 요청이 먼저 수정했거나, 모집 중인 공고의 필수 조건을 없애는 변경이거나, 자유 입력에 연락처·학원명이 들어 있으면 그대로 저장하지 않습니다. 확인 화면을 본 뒤 저장하는 사이에 취소·유지되는 면접이 달라졌으면 저장하지 않고 다시 확인받습니다.
3. 구인 본문과 과목·수강 대상·시간표를 한 트랜잭션으로 수정합니다. 중요 조건(추천 결과를 바꿀 수 있는 모든 입력: 과목, 수강 대상, 지역, 요일·시간, 기간·시작일, 수업 형태, 급여, 경력, 수업 외 업무, 조건별 필수/협의)이 바뀌었으면 `condition_version`을 올리고 `condition_changed_at`을 갱신하며 변경 전·후를 `job_event`에 남깁니다. 안내 문구만 고쳤다면 버전과 진행 중인 추천의 응답·기한을 그대로 둡니다.
4. 같은 트랜잭션에서 진행 중인 추천에 반영합니다(이메일 발송만 그 뒤에 합니다). 응답을 받는 중이면 [상대에게 다시 묻고](../04-matching/04-condition-reconfirm.md), 면접이 잡혀 있으면 [규칙에 따라 면접을 유지하거나 취소](../04-matching/05-continue-check.md)합니다. 원장이 이미 고른 면접 희망만 유지합니다. 미응답은 그대로 둡니다.

관련 테이블: `job_request`, `job_subject`, `job_grade`, `job_slot`, `job_event`, `academy`. 진행 중인 추천 반영: `match_case`, `match_round`.

설계 메모:

- 반복 요일·시작·종료 시각 또는 근무 기간이 바뀌어도 `condition_version`을 올립니다. 특정 날짜만 불가능하거나 추가로 가능한 예외 입력은 MVP에서 받지 않습니다.
- 지나간 추천 회차의 조건 사본(`match_round.snapshot`)과 그때의 버전은 바꾸지 않습니다. 공고 이력은 `job_event.changes`, 재응답 전후는 두 회차의 사본, 면접 변경 내역은 `progress_event.details`에서 읽습니다.
- 같은 조합의 재추천은 [추천 생성](../04-matching/01-recommendation-create.md) 기준을 따릅니다. 거절 시각 또는 무응답 기한 뒤에 중요 조건이 바뀌면 기본 14일의 대기를 면제하고 추천 자격을 다시 검사합니다. 종료된 회차를 다시 열지 않습니다.
- 모집 마감 시각은 중요 조건이 아니어서 고쳐도 `condition_version`을 올리지 않습니다. 마감이 지나 [자동으로 모집 중지된 공고](04b-job-auto-pause.md)는 마감을 늘린 뒤 [모집을 재개](04-job-status.md)합니다.
- 원장의 수정과 서버의 자동 모집 중지가 겹치면 `job_request.row_version`(잠금 버전)이 달라 나중 저장을 거절합니다.
- 모집 종료(`CLOSED`)한 공고는 다시 시작할 수 없습니다. 종료한 공고는 조건 수정도 할 수 없습니다.
- 필수 조건과 협의 가능한 조건의 허용 범위를 서버에서도 검증해야 합니다. 화면의 협의 가능 표시가 모든 조건을 생략해도 된다는 뜻은 아닙니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor academyOwner as 원장
    participant webApp as 웹 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    academyOwner->>webApp: 구인 조건 수정 후 변경 내용 확인하고 저장
    webApp->>backend: 양식과 공고 버전, 미리보기 확인값 전달
    backend->>postgres: 구인 소유자와 현재 상태 및 버전 조회
    postgres-->>backend: 현재 구인 정보
    backend->>backend: 권한과 버전 및 입력값과 중요 조건 변경 여부 검사
    backend->>backend: 취소·유지되는 면접이 확인 화면과 같은지 검사
    backend->>postgres: 구인과 과목 및 수강 대상과 시간표 수정
    backend->>postgres: 중요 조건이면 버전 증가와 변경 시각 및 변경 전후 이력 저장
    backend->>postgres: 진행 중인 추천의 회차 교체와 면접 처리 및 알림 저장
    postgres-->>backend: 같은 트랜잭션의 저장 결과
    backend-->>webApp: 변경된 공고와 버전 반환
    webApp-->>academyOwner: 수정 완료와 내 응답 유지 안내
```

</details>
