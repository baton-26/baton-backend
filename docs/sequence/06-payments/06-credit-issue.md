# 06-06. 적립금 지급과 내역 확인

[전체 목차](../README.md)

확정된 구인 정산에 따라 적립금을 한 번만 지급하고 원장이 내역을 확인합니다.

<!-- rendered-sequence -->
![06-06. 적립금 지급과 내역 확인](./images/06-credit-issue.svg)

[그림 크게 보기](./images/06-credit-issue.svg)

## 흐름 설명

1. 확정된 정산에 이미 적립금을 지급했는지 검사합니다.
2. 지급 내역·정산 완료·알림을 함께 기록합니다.
3. 원장은 어느 구인 때문에 적립됐는지와 사용 가능한 잔액을 확인합니다.
4. 재시도된 동일 지급 요청은 기존 결과를 반환합니다.

## 설계 메모

- **ERD 보완 예정:** 적립금 귀속 주체, 금액, 지급 사유, 원인 정산·구인, 중복 방지 식별자, 발생 시각. 지급 취소·정정은 원거래를 가리키는 별도 증감 내역으로 남기는 방식을 제안합니다.
- 잔액은 지급·사용·복원 내역과 예약 금액을 반영해야 합니다. 잔액 전용 테이블이 반드시 필요한 것은 아닙니다.
- 지급과 원장 조회는 시간적으로 별개입니다. 알림 발송 실패가 지급을 취소시키지는 않습니다.
- 원장 회원과 학원 중 누구의 잔액인지, 유효기간과 정정 권한은 정책 확정이 필요합니다. 알림의 정산 대상 연결도 기존 ERD 보완 대상입니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant settlement as 정산 처리
    participant credit as 적립금 처리
    participant db as PostgreSQL
    participant owner as 원장
    settlement->>credit: 확정 정산의 적립금 지급 요청
    credit->>db: 정산 상태와 기존 지급 잠금 조회
    db-->>credit: 지급 대상과 미지급 상태
    credit->>db: 지급 내역과 정산 완료 저장
    credit->>db: 지급 안내 알림 기록
    db-->>credit: 동일 트랜잭션 저장 완료
    credit-->>settlement: 지급 완료
    owner->>credit: 적립금 내역 조회
    credit->>db: 권한에 맞는 거래와 잔액 조회
    db-->>credit: 지급 사유와 사용 가능 잔액
    credit-->>owner: 적립금 잔액과 내역 표시
```

</details>
