# 06-07. 승인된 결제 취소와 적립금 복원

[전체 목차](../README.md)

취소가 허용된 주문을 처리하는 구현 제안입니다. 취소 가능 시점·금액과 서비스 이용 후 처리 정책은 아직 확정되지 않았습니다.

<!-- rendered-sequence -->
![06-07. 승인된 결제 취소와 적립금 복원](./images/07-payment-cancel.svg)

[그림 크게 보기](./images/07-payment-cancel.svg)

## 흐름 설명

1. 취소 권한과 서비스 이용 내역을 확인합니다.
2. 허용된 실제 결제 금액만 결제 대행사에서 취소합니다.
3. 사용했던 적립금은 원거래를 참조해 중복 없이 복원합니다.
4. 취소된 주문으로 새 모집·연결이 진행되지 않도록 이용 상태를 조정합니다.

## 설계 메모

- 이 그림은 실제 PG 결제분이 있는 주문의 흐름입니다. 전액 적립금 주문은 PG 호출 없이 DB의 취소·복원 절차를 수행합니다.
- 적립금을 현금으로 환불한다는 뜻이 아닙니다. 미채용 보상 적립과 결제 취소에 따른 원래 적립금 복원도 서로 다릅니다.
- 외부 취소 완료 후 DB 저장 실패는 원거래를 조회해 재처리합니다. 취소 응답이 불명확하면 재확인 전까지 취소 완료로 표시하지 않습니다.
- 취소 요청을 저장할 때 해당 주문의 신규 모집·제안·면접 확정을 보류하는 방식을 제안합니다. PG 취소 중 새 이용이 생기는 경합을 막고, 취소 실패가 확정되면 정책에 따라 보류를 해제합니다. 이미 잡힌 면접을 묵시적으로 취소하지 않습니다.
- 확정 면접이 있는 주문, 부분 취소, 복원 적립금 유효기간은 정책이 정해지기 전 자동 처리하지 않습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant operator as 취소 승인자
    participant payment as 결제 처리
    participant db as PostgreSQL
    participant pg as 결제 대행사
    operator->>payment: 승인된 취소 요청
    payment->>db: 결제와 서비스 이용 상태 조회
    db-->>payment: 원결제와 사용 적립금
    payment->>payment: 취소 권한과 허용 금액 검사
    payment->>db: 중복 없는 취소 요청 저장
    payment->>pg: 실제 결제분 취소 요청
    pg-->>payment: 검증된 취소 완료
    payment->>db: 취소 완료와 적립금 복원 저장
    payment->>db: 이용 상태 조정과 알림 기록
    db-->>payment: 동일 트랜잭션 저장 완료
    payment-->>operator: 취소와 복원 결과
```

</details>
