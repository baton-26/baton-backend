# 추천 대기 공고에 운영 안내와 메모 남기기

[시퀀스 문서 목차](../README.md)

운영자가 진행 중인 추천이 없는 공고를 확인하고, 원장에게 안내를 보내거나 운영팀에 메모를 남기는 흐름입니다. [작성과 회원 안내 API](../../operator-api.md#운영-안내와-내부-메모)에서 두 작성 경로와 조회 범위를 확인할 수 있습니다.

<!-- rendered-sequence -->
![추천 대기 공고에 운영 안내와 메모 남기기](./images/05-operator-job-note.svg)

[그림 크게 보기](./images/05-operator-job-note.svg)

1. 운영자는 운영 홈의 추천 대기 목록에서 공고를 엽니다. [운영자 공고 조회](../../operator-api.md)에서 마감 전 모집 중이고 학원이 승인됐으며 진행 수가 0건인 공고를 찾습니다. 학원 재검수는 보류로 분류하고 면접 진행을 기록한 건은 진행 수에서 뺍니다. 대기가 후보 부족을 뜻하지는 않습니다.
2. 백엔드는 운영 권한을 확인하고 공고 조건과 지난 추천 결과를 보여 줍니다. 조건 열람은 감사 기록에 남깁니다.
3. 운영자는 "사용자에게 전달할 안내" 또는 "내부 메모"를 씁니다. 둘 다 그 공고의 진행 이력으로 저장하며, 안내는 원장에게 보이고 내부 메모는 운영자에게만 보입니다. 안내를 저장할 때 원장에게 갈 알림도 함께 만듭니다.
4. 조건을 바꿔야 하면 원장이 직접 [구인 조건 수정](02-job-conditions-update.md)으로 반영합니다. 운영자가 급여나 시간을 대신 바꾸지 않습니다. 맞는 강사를 찾았다면 [운영자 직접 추천](../04-matching/06-operator-recommend.md)을 씁니다.

관련 테이블: `job_request`, `progress_event`(`job_request_id`, `event_type`, `visibility`), `notification`, `audit_event`, `account`.

설계 메모:

- 매칭이 없는 공고의 이력은 `progress_event.job_request_id`에 연결하고 `case_id`는 비웁니다. 이를 위해 의미 없는 매칭을 만들지 않습니다. 매칭이 있는 경우의 운영 안내와 내부 메모는 같은 테이블에 `case_id`로 남깁니다.
- 사건 종류는 `OPERATOR_NOTICE`(운영 안내)와 `INTERNAL_MEMO`(내부 메모), 열람 범위는 `PARTIES`와 `OPERATOR_ONLY`입니다.
- 안내는 공고의 원장 한 명 또는 매칭의 두 당사자에게만 서비스 안에서 전달합니다. 알림을 누르면 해당 대상의 현재 열람 자격과 원래 수신 기록을 모두 확인합니다.
- 공개 범위는 작성 경로로 정합니다. 같은 요청 ID를 재전송해도 기록·알림·감사가 추가되지 않습니다. 알림 저장 실패 시 함께 취소합니다.
- 원장이 먼저 상담을 요청하는 화면은 현재 디자인에 없습니다. 실시간 채팅이나 새로운 외부 메시징 기술을 전제로 하지 않습니다.
- 운영 안내에도 상대의 이름·연락처 같은 비공개 정보를 적지 않도록 안내합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor operatorUser as 운영자
    participant adminWeb as 운영 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    operatorUser->>adminWeb: 추천 대기 공고 열기
    adminWeb->>backend: 공고 ID로 조회 요청 전달
    backend->>postgres: 운영 권한 확인 후 공고 조건과 지난 추천 조회
    postgres-->>backend: 공고 조건과 추천 결과
    backend-->>adminWeb: 익명 범위의 조건과 진행 상황 반환
    operatorUser->>adminWeb: 운영 안내 또는 내부 메모 작성
    adminWeb->>backend: 대상과 요청 ID, 내용 전달
    backend->>postgres: 공고의 진행 이력 저장
    alt 운영 안내
        backend->>postgres: 원장에게 갈 알림 저장
    else 내부 메모
        backend->>backend: 알림 없이 운영자에게만 표시
    end
    postgres-->>backend: 저장 완료
    backend-->>adminWeb: 저장한 이력 반환
```

</details>
