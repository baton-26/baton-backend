# 양측이 정보 공개에 각각 동의하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)

확정한 면접의 상대에게 정해진 묶음의 정보를 공개하는 데 원장과 강사가 각각 동의합니다. 항목을 고르는 기능은 없습니다. 가입 약관과 별개의 동의이며 운영자가 대신할 수 없습니다.

동의 제출 결과에는 본인과 양측의 동의 여부만 있습니다. 실제 열람 버튼은 [공개 상태 조회](../../interview-api.md#공개-상태-조회)의 `canViewCounterpart`를 확인한 뒤 표시합니다. 면접 진행을 기록한 뒤에는 기존 동의로만 열람할 수 있습니다.

<!-- rendered-sequence -->
![양측이 정보 공개에 각각 동의하기](./images/05-disclosure-consent.svg)

[그림 크게 보기](./images/05-disclosure-consent.svg)

[미리보기와 동의 API](../../interview-api.md)는 원문을 본인 화면에만 제공합니다. 연락처를 채워도 동의는 별도로 받아야 합니다. 동의하기 전 장소가 바뀌면 원장은 새 장소를 다시 확인합니다. 종료된 동의의 제출을 반복해도 되살아나지 않습니다.

1. 화면에는 상대에게 공개될 내 정보의 실제 값을 보여 주고 확인받습니다. 원장은 학원명·담당자 연락처(`academy.contact`)·면접 장소, 강사는 이름·연락처입니다. 상대에게서 받을 정보는 종류만 보여 주며, 동의 전 상대의 실제 이름·연락처·면접 장소는 내려주지 않습니다.
2. 서비스는 고정된 매칭 당사자인지, 양측 면접 의사와 같은 일정 확정이 유효한지 확인합니다. 계정 활성·학원 검수·양방향 차단·제재·학원 제외 여부도 검사합니다. 첫 버전에는 문자 인증이 없어 연락처 인증 여부는 검사하지 않습니다. 채용 이의 확인 중에는 새 동의를 받지 않습니다.
3. 당사자가 확인한 안내문·공개 항목·계정 정보 버전·학원 정보 버전·일정이 최신 값과 일치할 때 그 사람 측의 동의를 저장합니다. 변경된 값을 사용자가 확인한 것처럼 몰래 대체하지 않습니다.
4. 양측 동의가 모두 현재 일정·정보에 유효해야 공개 가능합니다. 동의 감사와 공개 가능 전환, 양쪽의 서비스 알림을 같은 트랜잭션에 저장합니다. 상대 원문을 반환하는 열람 기능은 7-6에서 별도로 다룹니다.

v2 안내문으로 전환할 때 아직 종료되지 않은 v1 동의만 `NOTICE_CHANGED`로 종료합니다. 이미 종료한 동의의 시각과 사유, 기존 v2 동의는 유지합니다. v1 동의자는 동의 가능한 면접에서 새 미리보기와 안내를 확인하고 다시 동의합니다. 이전 미리보기를 그대로 제출하면 `revision`이 달라져 `409`가 반환됩니다.

**관련 테이블:** `disclosure_consent`, `match_case`, `interview`, `interview_slot`, `account`, `academy`, `account_block`, `account_sanction`, `instructor_excluded_academy`, `audit_event`, `notification`.

**유지할 제약:** 현재 동의는 `(case_id, side) WHERE ended_at IS NULL`로 한 사람 측에 한 건만 둡니다. 같은 요청의 중복 동의는 중복 행을 만들지 않습니다. 면접 회차는 동의한 후보 일정과 현재 `interview.schedule_version`을 함께 대조해 확인합니다.

**확정·보완:** 묶음 동의입니다. `disclosure_consent.fields`에는 동의할 때 보여 준 항목 목록을 남겨, 나중에 선택 항목이 생겨도 구조를 바꾸지 않게 합니다. 면접 장소는 `interview.venue`이며 비우면 공고를 등록한 학원의 주소입니다. 원장이 면접 시간 전에 장소를 바꾸는 것은 동의를 종료하지 않고 강사에게 알림만 보냅니다(알림 문구에 주소를 넣지 않습니다). 미채용·면접 취소·면접 미진행으로 매칭이 끝나면 동의를 종료합니다(`MATCH_CLOSED`). 채용 이의 접수도 즉시 동의를 종료합니다(`HIRING_DISPUTED`). 최종 결정으로 동의를 자동 복원하지 않습니다. 동의 철회 기능은 첫 버전에 없습니다. 선택 이력서를 언제 누구에게 공개할지는 미정이며 이 흐름에서 이력서 자동 공개를 가정하지 않습니다.

다음: [개인정보 열람](06-private-info-read.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor party as 원장 또는 강사
    participant service as 정보 공개 서비스
    participant database as PostgreSQL
    party->>service: 내 공개 정보 확인과 안내문 및 확인한 버전 제출
    service->>database: 당사자와 면접 및 현재 동의 잠금 조회
    database-->>service: 확정 일정과 최신 정보 및 이용 상태
    service->>service: 당사자·일정·채용 이의 및 공개 자격 검사
    alt 채용 이의 확인 중 또는 공개 자격 없음
        service-->>party: 동의 거절 및 상대 정보 비공개
    else 화면에서 확인한 버전과 현재 버전이 같음
        service->>database: 본인 측 동의와 필요 이력 저장
        service->>database: 양측의 현재 동의 충족 여부 검사 후 커밋
        database-->>service: 공개 가능 또는 상대 동의 대기
        service-->>party: 동의 결과와 다음 단계 안내
    else 정보 또는 일정이 바뀜
        service-->>party: 변경된 내용 확인 후 다시 동의 안내
    end
```

</details>
