# 운영자가 직접 추천하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)

운영자가 매칭 관리 화면에서 공고와 익명 프로필을 골라 양쪽에 추천을 보냅니다. 추천 대부분은 서버가 만들고, 이 흐름은 운영자가 보완할 때 씁니다. [운영자 API](../../operator-api.md)에서 요청과 응답 형식을 확인할 수 있습니다.

<!-- rendered-sequence -->
![운영자가 직접 추천하기](./images/06-operator-recommend.svg)

[그림 크게 보기](./images/06-operator-recommend.svg)

1. 운영자가 공고에서 15분간 유효한 익명 후보 번호로 조건을 비교합니다. 서비스는 운영 권한을 확인하고 조건 열람을 감사 기록에 남깁니다.
2. 서버 추천과 같은 자격을 검사합니다. 학원 인증(다시 검수받는 중인 학원 제외)과 모집 중 상태, 강사의 구직 상태, 차단·제재·[제외할 학원](../02-profiles/06-excluded-academy.md), 이미 진행 중인 조합인지를 봅니다. 자동 추천 수(기본 5명) 제한은 적용하지 않으므로 운영자 추천으로 그 수를 넘을 수 있습니다.
3. 비교 화면은 필수 조건의 충돌 사유를 표시합니다. 전송 직전에 조건 버전과 추천 자격을 재검사하며 달라졌으면 409로 거절합니다.
4. 추천할 수 있으면 매칭(`source = OPERATOR`, 추천한 운영자)과 추천 회차, 진행 이력, 양쪽 알림을 한 트랜잭션으로 저장합니다. 응답 기한과 익명 규칙은 [서버 추천](01-recommendation-create.md)과 같고 운영자 화면에는 "매칭 482131"처럼 표시합니다.

**관련 테이블:** `match_case`(`source`, `created_by`, `match_no`), `match_round`, `job_request`, `instructor_profile`, `instructor_excluded_academy`, `account_block`, `account_sanction`, `progress_event`, `notification`, `audit_event`.

**재전송과 재추천** 같은 요청 번호와 내용으로 다시 보내면 처음 저장한 회차와 기한을 반환합니다. 재추천 대기와 종료 사유별 제한은 자동 추천과 같습니다. 운영자의 전송 기록은 운영자만 확인합니다. 당사자에게는 일반 익명 추천으로 표시하며 운영자는 면접 의사를 대신 응답할 수 없습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor operator as 운영자
    participant service as 매칭 서비스
    participant database as PostgreSQL
    operator->>service: 공고와 익명 프로필 선택 후 추천 요청
    service->>database: 운영 권한과 양쪽 조건 및 제외 대상 조회
    database-->>service: 현재 조건과 진행 중 추천 수
    service->>service: 추천 자격과 필수 조건 충돌 검사
    alt 추천 가능
        service->>database: 매칭과 추천 회차 및 이력과 양쪽 알림 저장
        database-->>service: 트랜잭션 완료
        service-->>operator: 추천 완료와 양쪽 응답 기한
    else 양쪽 필수 조건 충돌 또는 자격 없음
        service-->>operator: 추천할 수 없음과 사유 안내
    end
```

</details>
