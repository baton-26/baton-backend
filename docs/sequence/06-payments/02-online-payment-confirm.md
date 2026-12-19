# 06-02. 온라인 결제 승인과 모집 시작

[전체 목차](../README.md)

실제 결제액이 있는 주문을 결제하고, 서버가 승인 결과를 확인하는 정상 흐름입니다. PG사는 미정입니다.

<!-- rendered-sequence -->
![06-02. 온라인 결제 승인과 모집 시작](./images/02-online-payment-confirm.svg)

[그림 크게 보기](./images/02-online-payment-confirm.svg)

## 흐름 설명

1. 원장이 결제 대행사 화면에서 카드 등 결제 수단을 인증합니다.
2. 바톤 서버가 저장된 주문과 금액으로 승인 결과를 검증합니다.
3. 결제 완료와 적립금 사용을 중복 없이 확정합니다.
4. 구인 조건과 학원 자격이 여전히 유효하면 모집을 시작합니다.

## 설계 메모

- 결제 성공 화면으로 돌아왔다는 사실만으로 모집을 시작하지 않습니다. PG 승인 확인 방식은 선택할 공급자 규격에 맞춰 확정합니다.
- **ERD 보완 예정:** 주문·PG 거래 식별자, 승인 금액·상태, 적립금 사용 내역, 처리 중복 방지 기준.
- 결제 완료와 적립금 사용 확정은 같은 DB 트랜잭션입니다. 외부 PG와 PostgreSQL을 하나의 트랜잭션으로 묶는다는 뜻은 아닙니다.
- 결제 완료 기록이 있으면 중복 요청에서 다시 승인·차감하지 않습니다. 결제는 완료됐지만 모집 활성화가 실패한 경우, 재처리할 수 있는 상태를 유지합니다. 자격이 사라졌으면 결제 완료·모집 보류로 표시하고 운영 정책에 따라 처리합니다.
- `job_request` 활성화와 `job_event` 기록은 같은 트랜잭션입니다. 이 결제 흐름은 기존 ERD의 결제 제외 범위를 보완하는 설계안입니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant owner as 원장 화면
    participant pg as 결제 대행사
    participant payment as 결제 처리
    participant db as PostgreSQL
    owner->>pg: 주문의 결제 수단 인증
    pg-->>owner: 인증 결과와 결제 식별자
    owner->>payment: 주문 결제 확인 요청
    payment->>db: 주문 금액과 처리 상태 조회
    db-->>payment: 미완료 주문과 예약 적립금
    payment->>pg: 저장된 금액으로 승인 확인
    pg-->>payment: 서버가 검증한 승인 결과
    payment->>db: 결제 완료와 적립금 사용 확정
    db-->>payment: 결제 완료 저장
    payment->>db: 현재 모집 자격 재검사 후 활성화
    db-->>payment: 모집 상태와 이력 저장
    payment-->>owner: 결제 완료와 모집 상태 표시
```

</details>
