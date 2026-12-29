# 면접 재조율 또는 취소하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

일정이 변경되면 기존 시간에 대한 확인과 공개 동의를 계속 사용하지 않습니다. 면접 전에는 원장과 강사 누구나 면접을 직접 취소할 수 있습니다. [일정 API](../../interview-api.md)는 화면에서 본 회차와 상태, 선택 후보를 확인합니다.

면접 전 재조율은 확정 일정 시작 전까지만 가능합니다. 예정 종료 시각 이후의 미진행 재조율은 [진행 여부 기록](08-interview-held-record.md)에서 사유와 함께 요청합니다.

<!-- rendered-sequence -->
![면접 재조율 또는 취소하기](./images/04-reschedule-cancel.svg)

[그림 크게 보기](./images/04-reschedule-cancel.svg)

1. 서비스는 요청자가 해당 매칭의 당사자인지 확인합니다. 이미 진행한 것으로 기록된 면접을 단순 취소로 바꾸지 않고 별도 정정 절차로 보냅니다. 면접 시간이 지난 면접은 취소할 수 없습니다. 화면이 오래돼 현재 상태와 다른 요청(이미 취소됨, 일정 회차가 바뀜)은 거절하고 최신 상태를 안내합니다.
2. 재조율은 일정 회차를 올리고 선택 후보·양측 확정 시각을 초기화합니다. 이전 후보는 이력으로 보존하고, 학원이 새 회차의 후보를 제시한 뒤 양측이 다시 확인합니다. 후속 단계에서 원장이 [면접을 진행하지 않았다고 기록](08-interview-held-record.md)한 뒤 "면접 일정 다시 잡기"를 고른 경우도 이 재조율로 들어옵니다. 다시 잡을 때 원장은 면접 장소도 다시 정할 수 있습니다.
3. 재검수 대기와 보완 요청 중에도 당사자는 기존 일정 확인과 취소가 가능합니다. 재조율은 재승인 후 가능합니다. 직접 취소는 한쪽의 요청만으로 바로 확정합니다. 면접을 `CANCELLED`로, 매칭을 `CLOSED`(`INTERVIEW_CANCELLED`)로 닫고 양측의 현재 공개 동의를 종료하며(`MATCH_CLOSED`) 상대에게 알립니다. 재조율·취소와 동의 종료, 진행·감사 이력·알림 기록을 같은 트랜잭션에서 처리합니다. 관련 행을 일정한 순서로 잠가 정보 열람과의 경합도 제어합니다.
4. 변경 후 새 개인정보 열람을 차단합니다. 취소한 쪽과 취소당한 쪽 모두 상대 정보를 더 볼 수 없습니다. 재조율이 끝나도 옛 동의를 되살리지 않고 같은 새 일정·최신 정보에 다시 동의받습니다. 외부 알림은 커밋 뒤 보냅니다.

**관련 테이블:** `interview`, `interview_slot`, `disclosure_consent.ended_at/end_reason`, `match_case`, `progress_event`, `audit_event`, `notification`.

**확정 규칙** 강사 선택 이후 재조율과 직접 취소는 한쪽이 바로 요청할 수 있습니다. 기존 일정을 해제한다는 점을 화면에서 먼저 안내합니다. 확정 시간이 시작되면 두 요청을 거절합니다. 단, 유효 일정이 변경·취소된 것으로 처리할 때 동의 종료를 미루지 않습니다. 직접 취소의 종료 사유는 `INTERVIEW_CANCELLED`이고 화면에는 "면접을 취소했어요" / "상대가 면접을 취소했어요"로 보여 줍니다. 직접 취소로 끝난 조합은 종료 뒤에 중요 조건이 바뀐 경우에만 다시 추천합니다. 조건 변경 때문에 끝나는 경우는 [면접 단계의 조건 변경](../04-matching/05-continue-check.md)을 따릅니다. 면접 장소만 바꾸는 것은 일정 변경이 아니며 공개 동의를 종료하지 않습니다. 이미 전달되거나 복사한 연락처를 회수하는 기능은 아닙니다.

다음: [새 후보 시간 제시](01-slots-propose.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor party as 원장 또는 강사
    participant service as 면접 서비스
    participant database as PostgreSQL
    party->>service: 재조율 또는 취소 요청과 화면에서 본 일정 회차
    service->>database: 관련 당사자와 면접 및 동의 잠금 조회
    database-->>service: 현재 일정과 동의 및 진행 기록 상태
    service->>service: 요청 권한과 변경 가능 상태 검사
    alt 재조율
        service->>database: 회차 증가와 선택 초기화 및 양측 동의 종료
    else 취소
        service->>database: 면접 취소와 매칭 종료 및 양측 동의 종료 저장
    end
    service->>database: 진행 및 감사 이력과 알림 저장 후 커밋
    database-->>service: 변경 완료
    service-->>party: 변경 상태와 추가 열람 중단 안내
```

</details>
