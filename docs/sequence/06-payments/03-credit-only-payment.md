# 06-03. 적립금으로 전액 결제

[전체 목차](../README.md)

등록비 전액을 적립금으로 지불하는 흐름입니다. 전액 사용 허용은 구현 제안이며 세부 사용 정책 확정이 필요합니다.

<!-- rendered-sequence -->
![06-03. 적립금으로 전액 결제](./images/03-credit-only-payment.svg)

[그림 크게 보기](./images/03-credit-only-payment.svg)

## 흐름 설명

1. 준비한 주문에 예약된 적립금이 등록비 전액을 충당하는지 확인합니다.
2. DB에서 적립금 사용과 주문 완료를 함께 저장합니다.
3. 모집 자격이 유효하면 모집을 시작합니다.
4. 외부 결제 대행사에 0원 결제를 요청하지 않습니다.

## 설계 메모

- 같은 주문의 중복 요청은 기존 완료 결과를 반환하며 적립금을 다시 차감하지 않습니다.
- 결제 완료와 모집 활성화가 분리되어 실패할 수 있으므로 활성화 재처리 또는 보류 상태가 필요합니다.
- 적립금을 사용한 구인이 미채용일 때 다시 얼마를 적립할지는 아직 미정입니다. 이 다이어그램이 재적립 정책까지 확정하지는 않습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant owner as 원장
    participant payment as 결제 처리
    participant db as PostgreSQL
    owner->>payment: 적립금 전액 결제 요청
    payment->>db: 주문과 적립금 예약 잠금 조회
    db-->>payment: 미완료 주문과 예약 금액
    payment->>payment: 실제 결제액 0원 확인
    payment->>db: 적립금 사용과 주문 완료 저장
    db-->>payment: 전액 적립금 결제 완료
    payment->>db: 자격 검사 후 모집 활성화
    db-->>payment: 모집 상태와 이력 저장
    payment-->>owner: 적립금 사용 내역과 모집 상태
```

</details>
