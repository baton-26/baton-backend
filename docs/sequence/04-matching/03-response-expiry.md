# 응답 기한이 지난 추천 정리와 결과 표시

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

기한까지 양쪽의 응답이 모이지 않은 최신 회차만 처리합니다. 거절한 회차는 [응답 시점](02-recommendation-response.md)에 이미 종료됩니다.

<!-- rendered-sequence -->
![응답 기한이 지난 추천 정리와 결과 표시](./images/03-response-expiry.svg)

[그림 크게 보기](./images/03-response-expiry.svg)

1. 정기 작업은 `expires_at`에 도달한 열린 회차를 찾습니다. 정기 작업이 늦어져도 조회에서는 기한에 종료된 것으로 표시하고, 응답·조건 변경 처리에서도 기한을 직접 검사합니다.
2. `match_case`를 잠그고, 대상이 현재 `RESPONDING` 매칭의 최신 열린 회차인지, 기한에 도달했는지 다시 확인합니다. 과거 회차, 대체·성사·거절된 회차는 건너뜁니다.
3. 미응답이 남아 있으면 회차의 `outcome`과 매칭의 `close_reason`을 `NOT_MATCHED`로, 매칭의 `state`를 `CLOSED`로 기록합니다. 양쪽의 `closed_at`에 원래 기한을 기록하고 자리를 비웁니다. 이력과 양측 종료 알림을 함께 저장하고 예정된 응답 요청은 더 보내지 않습니다.
4. 커밋 직후 [추천 작업](01-recommendation-create.md)이 새 추천 자격과 빈자리를 확인합니다. 모집을 중지·종료했거나 모집 마감이 지난 공고에는 새 추천을 만들지 않습니다. 닫힌 회차의 익명 조건은 조회할 수 있지만 응답할 수 없습니다.

**관련 테이블:** `match_round.expires_at`, `outcome`, `closed_at`, `match_case.state`, `close_reason`, `closed_at`, `progress_event`, `notification`.

**재추천과 알림** · 무응답은 원래 응답 기한, 거절은 거절 시각부터 같은 조합을 기본 14일간 다시 추천하지 않습니다. 그 기준 시각 뒤에 중요 조건이 바뀌면 대기를 면제하고 추천 자격을 다시 확인합니다. 열린 최신 회차에서 응답 기한 하루 전까지 미응답인 쪽에만 한 번 안내합니다. 재추천 횟수 제한은 없고 만료는 면접 이용 횟수에 포함하지 않습니다. 응답 기한 만료를 감지하는 작업의 주기는 미정입니다. 신규 추천의 빈자리를 보완하는 10분 주기와 별개입니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant scheduler as 정기 작업
    participant service as 매칭 서비스
    participant database as PostgreSQL
    participant next as 추천 작업
    scheduler->>service: 기한 도달 회차 정리
    service->>database: 기한 지난 열린 회차 조회
    loop 대상 회차별
        service->>database: 매칭 잠금 후 최신 회차와 상태·기한 확인
        alt 최신 열린 회차이며 기한까지 미응답
            service->>database: 원래 기한으로 회차와 매칭 종료 및 양측 알림 저장
            database-->>service: 커밋과 추천 자리 해제
            service->>next: 모집 중이면 다른 후보 탐색
        else 이미 종료·대체됐거나 기한 전
            service->>service: 변경 없이 건너뜀
        end
    end
    service-->>scheduler: 처리 결과
```

</details>
