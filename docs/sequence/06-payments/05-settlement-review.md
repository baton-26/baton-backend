# 06-05. 구인 종료 후 적립금 지급 대상 확인

[전체 목차](../README.md)

구인 한 건의 최종 결과와 실제 면접 진행 횟수를 확인합니다. 운영자 확인을 거쳐 정산을 확정하는 방식은 제안입니다.

<!-- rendered-sequence -->
![06-05. 구인 종료 후 적립금 지급 대상 확인](./images/05-settlement-review.svg)

[그림 크게 보기](./images/05-settlement-review.svg)

## 흐름 설명

1. 구인에 연결된 결제와 모든 매칭의 채용 결과를 확인합니다.
2. 실제 면접 진행이 인정된 건만 중복 없이 셉니다.
3. 미확인 결과·예정 면접 등 정산을 막는 사유가 없는지 확인합니다.
4. 지급 대상과 계산 근거를 확정한 뒤 적립금 지급으로 이어갑니다.

## 설계 메모

- **확정 정책:** 미채용일 때 실제 면접 0회는 50,000원, 1~4회는 25,000원, 5회는 12,500원을 다음 구인에 사용할 적립금으로 지급합니다. 현금 환불을 뜻하지 않습니다.
- `match_case.hiring_outcome`은 매칭별 결과입니다. **구인 전체의 최종 결과·정산 확정 상태·적용 정책 버전은 ERD 보완 대상**입니다. 마감 시각이 지났다는 이유만으로 미채용을 확정하지 않습니다.
- 부분 채용, 동일 강사의 반복 면접, 적립금 결제 구인의 재적립, 분쟁·미확인 결과 처리는 미정입니다. 이러한 건은 자동 정산하지 않고 정책 확인 대상으로 남깁니다.
- 5회를 넘는 집계는 정상 지급 구간으로 취급하지 않고 데이터·운영 예외로 확인합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant operator as 운영자
    participant settlement as 정산 처리
    participant db as PostgreSQL
    operator->>settlement: 종료 구인 정산 검토
    settlement->>db: 결제와 전체 매칭 결과 조회
    db-->>settlement: 결제 내역과 채용 결과
    settlement->>db: 실제 진행 인정 면접 조회
    db-->>settlement: 중복 없는 인정 면접 수
    settlement->>settlement: 미확인 결과와 예외 확인
    settlement-->>operator: 미채용 여부와 지급 예상액
    operator->>settlement: 근거 확인 후 정산 확정
    settlement->>db: 결과 재검사 후 정산 근거 저장
    db-->>settlement: 확정된 정산 판단
    settlement-->>operator: 지급 처리 가능 상태
```

</details>
