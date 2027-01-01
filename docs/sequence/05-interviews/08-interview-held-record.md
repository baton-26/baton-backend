# 면접 진행 여부 기록하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)

확정한 면접을 실제로 진행했는지 원장이 기록합니다. 운영자가 대신 기록할 수 있습니다. 전화·화상 면접도 진행한 것으로 봅니다. 운영자는 [매칭 화면](../../operator-api.md#매칭과-면접)의 지난 면접에서 대리 기록이 가능한 건을 고릅니다. 최신 매칭 UUID, 일정 회차와 확정 후보 UUID를 함께 보내고, 409 응답이면 최신 일정을 다시 불러옵니다.

**API** · [진행 여부 기록](../../interview-api.md#면접-진행-여부)은 예정 종료 시각부터 가능합니다. 진행 여부를 한 번 기록한 뒤에는 동일 요청만 재처리하며 기록 정정은 별도 정책을 정할 때까지 제공하지 않습니다.

`HELD` 처리 뒤에는 면접 상세 대신 [채용 결과에서 공개 상태를 확인](06-private-info-read.md)합니다. 양측 동의가 유지될 때만 서버가 허용한 연락처를 다시 열람합니다.

<!-- rendered-sequence -->
![면접 진행 여부 기록하기](./images/08-interview-held-record.svg)

[그림 크게 보기](./images/08-interview-held-record.svg)

1. 예정 시간이 지났다고 면접을 자동으로 완료 처리하지 않습니다. 원장이 "진행함" 또는 "진행하지 않음"을 고릅니다. 서비스는 기록자가 그 공고가 속한 학원의 원장이거나 권한 있는 운영자인지 확인합니다.
2. 진행함이면 진행 여부와 기록자·기록 시각을 저장하고 이어서 [채용 결과](09-hiring-result.md)를 고르게 합니다.
3. 진행하지 않음이면 사유(일정 취소 / 상대가 참석하지 않음 / 기타)를 반드시 받고 다음 단계를 고르게 합니다. "면접 일정 다시 잡기"는 [재조율](04-reschedule-cancel.md)로 넘기고, "매칭 종료"는 매칭을 `INTERVIEW_NOT_HELD`로 닫고 공개 동의를 끝낸 뒤(`MATCH_CLOSED`) 양쪽에 "면접이 진행되지 않아 종료되었습니다"로 알립니다.
4. 기록·진행 이력·알림을 한 트랜잭션으로 저장합니다. 같은 면접을 여러 번 입력해도 한 번만 반영하고, 고칠 때에는 누가 왜 바꿨는지 진행 이력에 남깁니다. 운영자가 대신 기록하면 감사 기록에도 남깁니다.

**관련 테이블:** `interview.held_status`, `not_held_reason`, `held_recorded_at`, `held_recorded_by`, `match_case.state`, `close_reason`, `disclosure_consent`, `progress_event`, `notification`, `audit_event`.

**미정·보완:** 미진행 사유의 "일정 취소"는 면접 시간이 지난 뒤 남기는 기록이며, 면접 전에 누르는 [직접 취소](04-reschedule-cancel.md)와 다른 기능입니다. 면접 미진행으로 끝난 조합은 종료 뒤에 중요 조건이 바뀐 경우에만 다시 추천합니다. 강사 화면에는 미진행 사유를 보여 주지 않고 종료 문구만 보여 줍니다. 강사가 기록에 동의하지 않을 때의 이의 제기 절차와 기록 기한은 아직 정하지 않았습니다. 유료 전환 시 면접 이용 1회는 "진행함" 기록을 기준으로 인정하며, 이용 인정·정정과 결제 이용권을 잇는 구조는 현재 ERD에 없어 결제 설계안에서 보완합니다. `schedule_version`은 재조율 회차이며 이용 횟수가 아닙니다.

다음: [채용 결과 기록](09-hiring-result.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor owner as 원장 또는 운영자
    participant service as 면접 서비스
    participant database as PostgreSQL
    owner->>service: 면접 진행 여부와 미진행 사유 제출
    service->>database: 매칭과 면접 및 기존 기록 잠금 조회
    database-->>service: 확정 일정과 현재 기록
    service->>service: 기록 권한과 입력값 검사
    alt 진행함
        service->>database: 진행 기록과 기록자 및 이력 저장
        service-->>owner: 채용 결과 선택 안내
    else 진행하지 않음 - 일정 다시 잡기
        service->>database: 미진행 사유 저장 후 재조율로 전환
        service-->>owner: 새 후보 시간 제시 안내
    else 진행하지 않음 - 매칭 종료
        service->>database: 미진행 사유와 매칭 종료 및 동의 종료와 알림 저장
        service-->>owner: 매칭 종료 완료
    end
```

</details>
