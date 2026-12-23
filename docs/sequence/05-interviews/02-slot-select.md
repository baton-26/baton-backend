# 강사가 면접 후보 시간 선택하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

강사가 학원이 제시한 후보 하나에 동의합니다. 이 단계는 원장 최종 확인 전이며 면접 확정이 아닙니다.

<!-- rendered-sequence -->
![강사가 면접 후보 시간 선택하기](./images/02-slot-select.svg)

[그림 크게 보기](./images/02-slot-select.svg)

1. 강사는 직접 날짜를 다시 입력하는 대신 서버가 발급한 후보 ID와 화면에서 확인한 일정 회차를 보냅니다.
2. 서비스는 강사 본인 여부와 진행 자격을 확인하고, 선택한 후보가 같은 매칭의 현재 회차에 속하는지 검사합니다. 다른 매칭·옛 회차의 후보 선택은 거절합니다.
3. 선택 후보와 강사의 해당 시간 동의, 진행 이력·알림 기록을 함께 저장합니다. 원장이 그 후보를 최종 확인할 때까지 확정으로 표시하지 않습니다.
4. 맞는 후보가 없다면 ‘가능한 시간이 없어요’를 통해 재조율을 요청합니다. 상대의 정확한 장소·연락처는 선택 성공 여부와 관계없이 공개 동의 전까지 숨깁니다.

**관련 테이블:** `interview.selected_slot_id`, `schedule_version`, `instructor_confirmed_at`, `interview_slot`, `progress_event`, `notification`.

[강사 응답 API](../../interview-api.md)에서 선택하면 해당 시간에 대한 강사 확인이 기록됩니다. 같은 선택은 한 번만 저장합니다. 유효한 선택을 바꾸려면 [재조율](04-reschedule-cancel.md)을 거칩니다. 원장이 확인하기 전에 선택 시간이 지나면 남은 후보를 다시 고를 수 있습니다. 다른 일정 요청은 현재 제시된 후보를 보존하고 회차를 한 번만 올립니다.

다음: [학원이 일정 최종 확인](03-schedule-confirm.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor instructor as 강사
    participant service as 면접 서비스
    participant database as PostgreSQL
    instructor->>service: 후보 ID와 일정 회차 선택 제출
    service->>database: 면접 잠금과 현재 후보 및 당사자 조회
    database-->>service: 최신 회차와 진행 상태
    service->>service: 본인 권한과 같은 매칭 및 회차 검사
    alt 선택할 수 있는 현재 후보
        service->>database: 선택 후보와 강사 확인 및 이력과 알림 저장
        database-->>service: 트랜잭션 완료
        service-->>instructor: 학원 최종 확인 대기
    else 지난 회차 또는 사용할 수 없는 후보
        service-->>instructor: 최신 후보 다시 확인 안내
    end
```

</details>
