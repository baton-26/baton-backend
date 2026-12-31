# 모집 마감이 지난 공고 자동 중지

[시퀀스 문서 목차](../README.md)

모집 마감 시각이 지난 공고를 서버가 모집 중지로 바꾸는 구현 계획입니다. 자동으로 종료하지 않으며, 원장이 마감을 늘린 뒤 모집을 재개할 수 있습니다.

<!-- rendered-sequence -->
![모집 마감이 지난 공고 자동 중지](./images/04b-job-auto-pause.svg)

[그림 크게 보기](./images/04b-job-auto-pause.svg)

1. 정기 작업이 모집 중(`OPEN`)이면서 모집 마감 시각(`closes_at`)이 지난 공고를 찾습니다.
2. 공고를 하나씩 다시 확인합니다. 그 사이 원장이 마감을 늘렸거나 상태를 바꿨으면 건너뜁니다. 원장의 수정과 겹치면 `row_version`(잠금 버전)이 달라 저장이 거절되므로 다음 실행에서 다시 확인합니다.
3. 상태를 모집 중지(`PAUSED`)로 바꾸고 `job_event`에 `AUTO_PAUSED`를 남깁니다. 서버가 한 일이므로 처리자는 비웁니다. 원장에게 보내는 "모집 마감이 지나 모집이 중지되었어요" 알림(`JOB_AUTO_PAUSED`)도 같은 트랜잭션에서 만듭니다.
4. 원장은 마감 시각을 늘린 뒤 [모집을 재개](04-job-status.md)합니다. 마감이 지난 채로는 재개할 수 없습니다.

관련 테이블은 `job_request`, `job_event`, `notification`입니다. 외부 발송 정책을 정하기 전까지 이 알림은 `notification_delivery`에 쌓지 않습니다.

설계 메모:

- 모집 중지이므로 새 추천을 만들지 않습니다. 진행 중인 추천과 면접은 그대로 진행하며 각 건의 절차에 따라 끝납니다. 추천의 응답 기한은 처음부터 모집 마감 시각을 넘지 않게 잡습니다.
- 모집 중지된 공고는 [게시판](03-job-board.md)에 나오지 않습니다.
- 마감 시각은 중요 조건이 아닙니다. 늘려도 `condition_version`을 올리지 않고 진행 중인 추천에 다시 묻지 않습니다.
- 정기 작업이 늦게 돌아도 결과가 같도록, 추천 작업과 모집 재개 요청은 마감 시각을 직접 검사합니다.
- 정기 작업은 PostgreSQL 잠금으로 한 번에 하나만 실행합니다. 기본 실행 간격은 이전 실행이 끝난 뒤 1분입니다. [마감 연장 API](../../job-api.md#마감과-연장)로 마감을 늘린 뒤 중지한 공고를 재개할 수 있습니다.
- `JOB_AUTO_PAUSED`는 원장의 추천 알림함에 표시합니다. [이메일 발송 대상](../../notification-settings-api.md)에는 포함하지 않습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant scheduler as 정기 작업
    participant service as 구인 서비스
    participant database as PostgreSQL
    scheduler->>service: 모집 마감이 지난 공고 처리 요청
    service->>database: 모집 중이고 마감 시각이 지난 공고 조회
    database-->>service: 대상 공고 목록
    loop 공고 한 건씩
        service->>service: 모집 중 상태와 마감 시각 다시 확인
        alt 여전히 마감이 지난 모집 중 공고
            service->>database: 모집 중지 전환과 모집 이력 및 원장 알림 저장
            database-->>service: 트랜잭션 완료
        else 원장이 먼저 마감을 늘렸거나 상태를 바꿈
            service->>service: 바꾸지 않고 건너뜀
        end
    end
    service-->>scheduler: 처리 결과
```

</details>
