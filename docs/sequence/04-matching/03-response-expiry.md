# 응답 기한이 지난 추천 정리와 결과 표시

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

기본 1분마다 응답 기한이 가까운 회차와 지난 회차를 확인합니다. 아래 그림은 기한이 지난 경우의 흐름입니다. 거절한 회차는 [응답 시점](02-recommendation-response.md)에 이미 종료됩니다.

<!-- rendered-sequence -->
![응답 기한이 지난 추천 정리와 결과 표시](./images/03-response-expiry.svg)

[그림 크게 보기](./images/03-response-expiry.svg)

1. 정기 작업은 `expires_at`에 도달한 열린 회차를 찾습니다. 정기 작업이 늦어져도 [추천 목록과 상세](../../recommendation-api.md)에서는 기한 정각부터 보이지 않습니다. 늦게 들어온 새 응답도 기한을 검사해 만료를 먼저 반영한 뒤 409로 거절합니다.
2. `match_case`를 잠그고, 대상이 현재 `RESPONDING` 매칭의 최신 열린 회차인지, 기한에 도달했는지 다시 확인합니다. 과거 회차, 대체·성사·거절된 회차는 건너뜁니다.
3. 미응답이 남아 있으면 회차의 `outcome`과 매칭의 `close_reason`을 `NOT_MATCHED`로, 매칭의 `state`를 `CLOSED`로 기록합니다. 양쪽의 `closed_at`에 원래 기한을 기록하고 자리를 비웁니다. 이력과 양측 종료 알림을 함께 저장하고 예정된 응답 요청은 더 보내지 않습니다.
4. 커밋 직후 [추천 작업](01-recommendation-create.md)이 새 추천 자격과 빈자리를 확인합니다. 모집을 중지·종료했거나 모집 마감이 지난 공고에는 새 추천을 만들지 않습니다. 닫힌 회차의 익명 조건 사본은 보존합니다. 현재 조회 API는 기한이 남은 열린 회차만 반환합니다.

**관련 테이블:** `match_round.expires_at`, `outcome`, `closed_at`, `match_case.state`, `close_reason`, `closed_at`, `progress_event`, `notification`, `notification_delivery`.

## 기한 전 안내와 재추천

- 처음 정한 응답 기간이 24시간을 넘으면 기한 하루 전부터 기한 직전까지 첫 점검에서 미응답자에게만 회차당 한 번 `RESPONSE_DUE_SOON`을 남깁니다. 처음부터 24시간 이하라면 도착 알림만 남깁니다.
- 서비스 안 안내와 이메일 발송 여부를 따로 기록합니다. 수신 설정이 꺼져 있거나 한국 시각 09시 이상 21시 미만에 보낼 기회가 없으면 발송을 건너뜁니다. 본인이 응답하면 본인 것만, 회차가 끝나면 양측의 해당 회차 발송 대기를 취소합니다.
- 기한 점검은 [설정](../../architecture.md#추천-응답-기한-점검)에서 기본 1분으로 정합니다. 한 회차를 저장하지 못해도 다음 회차를 처리하고 실패한 건은 다음 점검에서 다시 확인합니다. 빈자리 보충을 놓치면 기본 10분 주기의 추천 작업이 다시 확인합니다.
- 무응답은 원래 응답 기한, 거절은 거절 시각부터 같은 조합을 기본 14일간 다시 추천하지 않습니다. 거절 시각 또는 원래 응답 기한 이후에 중요 조건이 바뀌면 남은 대기를 면제하고 추천 자격을 다시 확인합니다. 재추천 횟수 제한은 없고 만료는 면접 이용 횟수에 포함하지 않습니다.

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
