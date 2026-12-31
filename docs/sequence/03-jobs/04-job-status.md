# 모집 시작·중지·재개·종료와 게시판 공개

[시퀀스 문서 목차](../README.md)

같은 구인 공고의 모집 상태와 게시판 공개 여부를 바꾸고 그 이력을 남기는 구현 계획입니다.

<!-- rendered-sequence -->
![모집 시작·중지·재개·종료와 게시판 공개](./images/04-job-status.svg)

[그림 크게 보기](./images/04-job-status.svg)

1. 원장은 모집 시작·중지·재개·종료 또는 게시판 공개 전환을 요청합니다. 백엔드는 학원 소유 권한과 현재 상태에서 허용되는 요청인지 확인합니다. 초안에서 모집 중으로, 모집 중과 모집 중지 사이를 오갈 수 있고, 모집 종료는 최종이라 다시 시작할 수 없습니다.
2. 모집 중으로 바꾸려면 학원 인증이 승인되어 있고, 필수 조건이 모두 유효하며, 모집 마감 시각이 지나지 않았어야 합니다. 마감이 지나 자동으로 모집 중지된 공고는 마감 시각을 늘린 뒤에 재개합니다. 초기 무료 운영에서는 결제를 확인하지 않습니다.
3. 같은 `job_request`의 상태를 바꾸고 처리자·사건 종류·조건 버전을 `job_event`에 함께 기록합니다. 상태 변화가 없는 중복 요청을 새 변화처럼 계속 기록하지 않습니다.
4. 모집을 중지하거나 종료하면 새 추천을 만들지 않습니다. 진행 중인 추천과 면접은 그대로 진행하며 각 건의 절차에 따라 끝납니다.

관련 테이블: `academy`, `job_request`, `job_event`. 진행 중인 추천·면접의 상태는 `match_case`, `match_round`, `interview`에서 따로 관리합니다.

설계 메모:

- 상태 값은 `DRAFT`(초안) / `OPEN`(모집 중) / `PAUSED`(모집 중지) / `CLOSED`(모집 종료)이고, 이력의 사건 종류는 `OPENED` / `PAUSED` / `AUTO_PAUSED`(모집 마감이 지나 서버가 중지) / `RESUMED` / `CLOSED` / `CONDITION_CHANGED` / `BOARD_ON` / `BOARD_OFF`입니다.
- 게시판 공개는 모집 상태와 별개입니다. 공개를 꺼도 추천은 진행하고, 공개를 켜도 모집 중이 아니면 [게시판](03-job-board.md)에 나오지 않습니다.
- 모집 마감 시각이 지나면 추천 응답을 더 받지 않습니다. 마감이 지난 공고는 자동으로 종료하지 않고 서버가 [모집 중지로 바꿉니다](04b-job-auto-pause.md). 원장이 마감을 늘리면 다시 재개할 수 있습니다(2026-12-16 확정).
- 채용을 기록해도 공고를 자동으로 종료하지 않습니다. 원장이 [채용을 기록](../05-interviews/09-hiring-result.md)할 때 모집을 종료할지 바로 묻고, 종료하겠다고 하면 그때 종료합니다(2026-12-17 확정).
- 인증된 학원이 다시 검수받는 동안에는 모집 중 공고의 상태를 바꾸지 않습니다. 기존 추천 응답과 익명 일정 조회·취소는 허용합니다. 새 추천, 일정 조율과 확정, [정보 공개](../../interview-api.md)는 재승인까지 보류합니다.
- 원장의 상태 변경과 서버의 자동 모집 중지가 겹치면 `job_request.row_version`(잠금 버전)이 달라 나중 저장을 거절하고 현재 상태를 다시 보여 줍니다.
- 모집 상태 안내처럼 매칭이 없는 공고 알림은 `notification.job_request_id`로 공고에 연결합니다.
- 예전 문서의 재공고와 후보 수 기록은 없어졌습니다. 유료 전환 시 결제 이용 자격과의 연결은 결제 설계안에서 다시 정합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor academyOwner as 원장
    participant webApp as 웹 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    academyOwner->>webApp: 모집 시작이나 중지 및 재개와 종료 또는 게시판 공개 선택
    webApp->>backend: 구인 ID와 상태 변경 요청 전달
    backend->>postgres: 소유 권한과 현재 상태 및 학원 인증 조회
    postgres-->>backend: 현재 구인 상태와 조건 및 인증 상태
    backend->>backend: 가능한 상태 전환과 모집 시작 조건 검사
    alt 변경 가능
        backend->>postgres: 같은 구인의 상태 변경과 모집 이력 함께 저장
        postgres-->>backend: 저장 완료
        backend-->>webApp: 변경된 상태와 다음 행동 안내
        webApp-->>academyOwner: 현재 모집 상태 표시
    else 인증 대기 또는 허용되지 않는 전환
        backend-->>webApp: 변경할 수 없는 이유 반환
        webApp-->>academyOwner: 필요한 조치 안내
    end
```

</details>
