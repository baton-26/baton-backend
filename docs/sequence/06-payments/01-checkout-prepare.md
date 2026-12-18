# 06-01. 등록비와 적립금 확인

[전체 목차](../README.md)

원장이 구인 등록비와 사용할 적립금을 확인하고 결제를 준비하는 흐름입니다. 온라인 결제·적립금 사용은 확정 요구이며, 아래 주문·적립금 예약 방식은 구현 제안입니다.

<!-- rendered-sequence -->
![06-01. 등록비와 적립금 확인](./images/01-checkout-prepare.svg)

[그림 크게 보기](./images/01-checkout-prepare.svg)

## 흐름 설명

1. 원장이 등록비와 사용 가능한 적립금을 확인합니다.
2. 서버가 구인의 소유권·학원 인증·필수 조건과 금액을 다시 검사합니다.
3. 주문을 만들면서 사용할 적립금을 예약해 다른 결제에 중복 사용하는 것을 막습니다.
4. 실제 결제액이 남으면 온라인 결제로, 전액 적립금이면 별도 전액 결제 흐름으로 이어집니다.

## 설계 메모

- **ERD 보완 예정:** 주문, 결제, 적립금 내역·예약을 저장할 구조가 현재 26개 테이블에 없습니다. 물리 테이블명과 수는 아직 확정하지 않았습니다.
- 주문 생성과 적립금 예약은 같은 DB 트랜잭션에서 처리하며, 중복 요청은 같은 주문으로 처리하는 방식을 제안합니다. 외부 결제 중 DB 잠금을 계속 유지하지 않습니다.
- 예약을 생성할 때 최신 사용 가능 잔액을 잠금 또는 조건부 갱신으로 다시 확인합니다. 화면을 열었을 때의 잔액만 믿으면 서로 다른 두 주문이 같은 적립금을 동시에 예약할 수 있습니다.
- 적립금 소유 주체, 사용 한도, 만료 기준은 정책 확정이 필요합니다. 화면에서 보낸 금액을 결제 기준으로 그대로 신뢰하지 않습니다.
- 다음: [온라인 결제 승인](./02-online-payment-confirm.md), [적립금 전액 결제](./03-credit-only-payment.md).

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant owner as 원장
    participant payment as 결제 처리
    participant db as PostgreSQL
    owner->>payment: 결제 화면 열기
    payment->>db: 구인과 사용 가능 적립금 조회
    db-->>payment: 구인 상태와 잔액
    payment-->>owner: 등록비 5만 원과 잔액 표시
    owner->>payment: 사용할 적립금으로 결제 요청
    payment->>db: 소유권과 인증 상태 재검사
    db-->>payment: 결제 가능 구인
    payment->>payment: 서버에서 실제 결제액 계산
    payment->>db: 주문 생성과 적립금 예약
    db-->>payment: 주문 ID와 확정 결제액
    payment-->>owner: 해당 주문으로 결제 진행
```

</details>
