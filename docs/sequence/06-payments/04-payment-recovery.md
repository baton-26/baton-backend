# 06-04. 결제 결과 지연과 실패 복구

[전체 목차](../README.md)

결제 화면이 닫히거나 응답이 끊겨 결과가 불명확한 주문을 확인합니다. 아래 그림은 PG 조회에서 최종 실패가 확인된 경우입니다.

<!-- rendered-sequence -->
![06-04. 결제 결과 지연과 실패 복구](./images/04-payment-recovery.svg)

[그림 크게 보기](./images/04-payment-recovery.svg)

## 흐름 설명

1. 완료되지 않은 주문을 서버에서 다시 조회합니다.
2. 결제 대행사에 실제 승인 여부를 확인합니다.
3. 최종 실패가 확인된 주문만 실패 처리하고 예약 적립금을 풀어줍니다.
4. 승인된 주문이면 실패 처리 대신 정상 결제 완료 흐름으로 이어갑니다.

## 설계 메모

- 타임아웃은 결제 실패와 다릅니다. 결과가 불명확한 동안 적립금 예약을 성급히 해제하지 않습니다.
- 승인 확인과 실패 복구가 동시에 실행되어도 중복 처리되지 않도록 주문 상태·처리 키를 검사합니다. 실패 확정과 예약 해제는 같은 DB 트랜잭션입니다.
- PG 콜백·웹훅을 사용한다면 발신 검증 후에도 저장된 주문·금액과 대조합니다. 공급자, 재확인 주기, 최종 수동 확인 기준은 미정입니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant retry as 재확인 작업
    participant payment as 결제 처리
    participant db as PostgreSQL
    participant pg as 결제 대행사
    retry->>payment: 미완료 주문 재확인
    payment->>db: 주문과 거래 식별자 조회
    db-->>payment: 확인 대기 주문
    payment->>pg: 최종 결제 상태 조회
    pg-->>payment: 승인되지 않은 최종 실패
    payment->>db: 주문 상태 재검사와 실패 확정
    payment->>db: 해당 주문의 적립금 예약 해제
    db-->>payment: 실패와 예약 해제 함께 저장
    payment-->>retry: 실패 처리 완료
```

</details>
