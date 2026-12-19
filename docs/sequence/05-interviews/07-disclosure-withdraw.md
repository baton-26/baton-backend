# 정보 공개 동의 철회하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

> **첫 버전 범위 밖입니다.** 출시 버전에는 동의 철회 버튼이 없습니다. 상대에게 정보를 더 보여 주고 싶지 않으면 [면접 직접 취소](04-reschedule-cancel.md)를 쓰며, 취소하면 양쪽 정보가 모두 가려집니다. `disclosure_consent.end_reason`의 `WITHDRAWN`은 남겨 두되 쓰지 않습니다. 아래는 나중에 철회 기능을 넣을 때 참고할 흐름입니다.

당사자가 철회하면 해당 매칭의 추가 개인정보 열람을 중단합니다. 운영팀 문의 접수와 실제 동의 종료를 구분한 구현 전 제안 흐름입니다.

<!-- rendered-sequence -->
![정보 공개 동의 철회하기](./images/07-disclosure-withdraw.svg)

[그림 크게 보기](./images/07-disclosure-withdraw.svg)

1. 본인이 당사자인 매칭의 공개 동의를 철회합니다. 다른 회원의 동의를 대신 철회하는 API로 사용하지 않습니다.
2. 현재 동의의 종료 시각·사유를 기록합니다. 한쪽 철회만으로도 양측 유효 동의 조건이 깨지므로 추가 열람이 중단됩니다. 관련 현재 동의를 종료하는 처리와 감사·알림 기록을 같은 트랜잭션에 둡니다.
3. 커밋 후 화면의 개인정보를 지우고 외부 알림을 별도로 전달합니다. 알림 발송 실패 때문에 동의를 유지하거나 복구하지 않습니다.
4. 다시 공개하려면 현재 일정과 정보에 새 동의를 받아야 합니다. 철회를 취소했다는 이유만으로 종료된 동의를 되살리지 않습니다.

**관련 테이블:** `disclosure_consent.ended_at/end_reason`, `audit_event`, `notification`, `match_case`, `interview` 및 당사자 회원 행.

**미정·제안:** Figma에는 ‘동의 철회 요청 → 운영팀 요청’ 문구가 있습니다. 사용자 자신의 철회는 즉시 추가 열람을 중단하고, 상담이 필요한 사항만 운영팀에 보내는 방향을 권장합니다. 철회가 면접 일정 취소나 유료 이용권 취소까지 의미하지는 않습니다. 이미 상대가 복사한 연락처를 회수할 수 없다는 점도 화면에 알려야 합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor party as 매칭 당사자
    participant service as 정보 공개 서비스
    participant database as PostgreSQL
    party->>service: 이 매칭의 공개 동의 철회
    service->>database: 당사자와 면접 및 현재 양측 동의 잠금 조회
    database-->>service: 현재 동의 상태
    service->>service: 본인 권한과 처리 여부 검사
    alt 아직 유효한 동의가 있음
        service->>database: 현재 동의 종료와 감사 및 알림 기록 저장
        database-->>service: 트랜잭션 완료
        service-->>party: 철회 완료와 추가 열람 중단
    else 이미 종료됨
        service-->>party: 현재 종료 상태 안내
    end
```

</details>
