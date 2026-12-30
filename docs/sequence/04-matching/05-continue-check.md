# 면접 단계의 조건 변경: 면접 유지 또는 취소

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)

양쪽이 면접을 희망해 일정을 조율하거나 면접이 확정된 단계에서 중요 조건이 바뀐 경우의 처리입니다. 상대에게 계속 진행할지 묻지 않습니다. 저장 전에 결과를 미리 보여 주고, 규칙에 따라 면접을 유지하거나 취소합니다.

<!-- rendered-sequence -->
![면접 단계의 조건 변경: 면접 유지 또는 취소](./images/05-continue-check.svg)

[그림 크게 보기](./images/05-continue-check.svg)

> 취소·유지 목록은 미리보기에서 확인합니다. 저장할 때는 목록을 대표하는 `impact.confirmation` 값을 `confirmation`에 담아 변경안과 함께 보냅니다. 성공하면 갱신된 공고 또는 프로필을 받습니다.

1. 대상은 `INTERVIEWING` 상태이고 면접을 아직 진행하지 않은 매칭입니다. 정보 공개 동의 여부와 관계없이 같은 규칙을 씁니다. 이미 진행했거나 면접 시간이 지난 건은 건드리지 않습니다.
2. 조건을 바꾸려는 쪽이 저장하기 전에 서버가 결과를 미리 계산해 "면접 N건 취소, M건 유지"와 각 대상을 익명 번호로 보여 줍니다. 첫 추천보다 면접 유지 범위가 넓습니다. 바꾼 항목이 양쪽 모두 필수이고 서로 맞지 않을 때만 취소하고, 그 밖에는 유지합니다.
3. 저장 요청에는 [미리보기](../../condition-api.md)의 대상과 변경안을 나타내는 `confirmation`을 함께 보냅니다. 저장 시점에 다시 계산한 목록이 다르면 저장하지 않고 다시 확인받습니다. 같으면 조건 저장과 면접 처리를 한 트랜잭션에서 정해진 잠금 순서로 실행합니다.
4. 취소되는 매칭은 면접을 `CANCELLED`로, 매칭을 `CLOSED`(`close_reason = CONDITION_CHANGED`)로 닫고 현재 공개 동의를 종료합니다(`MATCH_CLOSED`). 지난 `MATCHED` 회차는 그대로 보존합니다. 양쪽에는 "조건이 변경되어 종료되었습니다"로 알립니다. 거절이 아니므로 재추천 대기 기간을 적용하지 않습니다.
5. 유지되는 매칭은 면접과 공개 동의를 그대로 두고 상대에게 변경 전·후를 반드시 알립니다(`CONDITION_CHANGE_NOTICE`). 상대가 고르는 버튼은 없으며, 마음이 바뀌면 [면접 직접 취소](../05-interviews/04-reschedule-cancel.md)를 씁니다.

**관련 테이블:** `match_case`(`state`, `close_reason`), `interview`(`state`), `disclosure_consent`, `job_request`와 `instructor_profile`의 `condition_version`·`condition_changed_at`, `job_event`, `progress_event`(`details`에 변경 전·후), `notification`.

**확정·보완:** 이전 설계의 계속 진행 여부 확인(`CONTINUE_CHECK` 회차, `CONDITION_STOPPED` 종료 사유)은 없앴습니다. 변경 전·후는 `progress_event.details`에 남깁니다. 잠금 순서는 조건의 주인(공고 또는 프로필) → 매칭 → 면접 → 공개 동의로 고정합니다. 저장한 변경마다 이력을 남기고 [면접 상세](../../interview-api.md)에서 해당 성사 회차의 변경 전후를 읽습니다. 파일 이름(`05-continue-check.md`)은 다른 문서의 링크를 유지하려고 그대로 두었습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor changer as 원장 또는 강사
    participant service as 바톤 백엔드
    participant database as PostgreSQL
    changer->>service: 바꿀 조건으로 영향 미리보기 요청
    service->>database: 진행 예정인 면접과 양측 조건 조회
    database-->>service: 대상 매칭과 필수 조건
    service-->>changer: 취소·유지 목록과 impact.confirmation
    changer->>service: 같은 변경안과 confirmation으로 저장 요청
    service->>database: 공고 또는 프로필과 대상 매칭 잠금
    database-->>service: 최신 조건과 면접 상태
    service->>service: 변경안과 다시 계산한 결과 검증
    alt 확인한 내용과 일치
        service->>database: 조건과 변경 이력 저장
        service->>database: 취소 대상은 면접·매칭·공개 동의 종료 및 알림
        service->>database: 유지 대상은 전후 이력과 상대 알림 저장
        database-->>service: 같은 트랜잭션에서 처리 완료
        service-->>changer: 저장된 공고 또는 프로필
    else 변경안이나 결과가 달라짐
        service-->>changer: 409 충돌, 최신 정보로 다시 미리보기
    end
```

</details>
