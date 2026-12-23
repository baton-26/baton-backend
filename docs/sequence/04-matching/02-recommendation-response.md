# 추천에 면접 희망 또는 거절로 응답하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

원장과 강사가 각자 받은 추천에 면접 희망 또는 거절을 고릅니다. 면접 희망은 채용 확정이나 연락처 공개를 뜻하지 않습니다. [응답 API](../../recommendation-api.md)에서 해당 회차의 본인 선택만 받습니다.

<!-- rendered-sequence -->
![추천에 면접 희망 또는 거절로 응답하기](./images/02-recommendation-response.svg)

[그림 크게 보기](./images/02-recommendation-response.svg)

1. 서비스는 로그인한 회원이 그 매칭의 당사자인지 확인합니다. 원장이면 공고가 속한 학원의 소유자, 강사이면 추천된 본인이어야 하며 요청에 적힌 회원 ID나 역할은 믿지 않습니다.
2. 매칭 ID와 화면에서 본 회차 ID를 받습니다. `match_case`를 잠그고 최신 회차인지, 열려 있는지, 기한 전인지, 차단·제재 등 제한이 없는지 확인합니다. 기한에 도달하면 [무응답 종료](03-response-expiry.md)를 적용합니다.
3. 응답과 시각을 기록합니다. 한쪽이 거절하면 회차와 매칭을 즉시 닫습니다(`outcome = NOT_MATCHED`, `state = CLOSED`, `close_reason = NOT_MATCHED`). 둘의 `closed_at`은 거절 시각입니다. 빈자리가 생기며 이력과 상대 알림을 함께 저장합니다. 양쪽에 종료 결과를 바로 보여 주고, 구체적인 거절·제외 사유는 알리지 않습니다.
4. 한쪽만 희망하면 응답한 사람에게 결과 대기를 표시합니다. 양쪽이 희망하면 회차를 `MATCHED`로 닫고 매칭을 `INTERVIEWING`으로 바꿉니다. 면접(`SCHEDULING`)을 생성하거나 기존 면접 행을 다시 쓰고 성사를 알립니다.
5. 거절을 커밋한 직후 [추천 작업](01-recommendation-create.md)이 모집 중인 공고의 빈자리를 다시 확인해 다른 후보를 찾습니다. 같은 조합의 재추천 대기는 거절 시각부터 시작합니다.

**관련 테이블:** `match_round.owner_intent`, `instructor_intent`, 각 응답 시각, `outcome`, `closed_at`, `match_case.state`, `close_reason`, `closed_at`, `interview`, `progress_event`, `notification` 및 회원·차단·제재 관련 테이블.

**중복·지연 응답**은 같은 회차의 같은 요청이면 저장·알림·추천을 반복하지 않고 현재 결과를 돌려줍니다. 이미 끝났거나 대체된 회차에 새 응답이 오면 `409`와 최신 상태를 안내합니다. 상대의 응답 내역은 보여 주지 않습니다. 기한 전이고 상대가 아직 답하지 않은 열린 회차에서만 희망을 거절로 바꿀 수 있습니다. 거절한 뒤에는 되돌릴 수 없습니다. 양쪽이 동시에 희망하면 일정 조율은 한 번만 시작합니다.

다음: [면접 후보 시간 제시](../05-interviews/01-slots-propose.md) · 기한이 지난 경우: [응답 기한이 지난 추천 정리](03-response-expiry.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor party as 원장 또는 강사
    participant service as 매칭 서비스
    participant database as PostgreSQL
    participant next as 추천 작업
    party->>service: 매칭 ID와 회차 ID 및 희망 또는 거절
    service->>database: 매칭 잠금 후 당사자·회차·기한 재확인
    alt 같은 요청 재전송 또는 이미 종료·대체
        service-->>party: 중복은 현재 결과, 새 응답은 최신 상태 안내
    else 기한 도달
        service->>service: 무응답 종료 절차 적용
        service-->>party: 매칭 종료
    else 한쪽 거절
        service->>database: 거절 기록과 즉시 종료, 이력·상대 알림 저장
        database-->>service: 커밋과 추천 자리 해제
        service->>next: 모집 중이면 다른 후보 추천 요청
        service-->>party: 종료 결과
    else 양쪽 모두 희망
        service->>database: 회차 성사와 면접 조율 시작 및 이력·알림 저장
        service-->>party: 매칭 성사
    else 한쪽만 희망
        service->>database: 본인 응답과 시각 저장
        service-->>party: 결과 대기
    end
```

</details>
