# 학원 인증 신청

[시퀀스 문서 목차](../README.md)

저장한 학원 정보로 인증을 신청하는 구현 계획입니다. 서류 파일은 받지 않습니다. 보완 요청을 받은 뒤 다시 신청하는 경우도 같은 흐름입니다.

<!-- rendered-sequence -->
![학원 인증 신청](./images/02-academy-verification-submit.svg)

[그림 크게 보기](./images/02-academy-verification-submit.svg)

1. 원장은 학원 정보를 확인하고 인증을 신청합니다. 사업자등록번호·대표자 이름·개업일자는 신청할 때 필수입니다.
2. 백엔드는 학원 소유 권한과 필수 정보의 형식을 확인합니다. 신청 당시 학원의 `verification_version`도 함께 확인합니다.
3. 서버가 학원의 신청 직전 상태와 이전 검수 결과를 확인해 [유형과 회차](../../academy-api.md#신청-유형과-회차)를 정합니다. 대기 상태와 입력값 사본(`submitted_snapshot`)을 함께 저장하고 접수증에 `verificationType`과 `roundNo`를 반환합니다. 화면에서 확인한 버전과 현재 버전이 다르면 바뀐 내용을 다시 확인하게 합니다.
4. 원장은 검수 대기 상태를 확인하고, 운영자는 입력된 정보를 국세청 조회 결과와 대조해 심사를 진행합니다.

관련 테이블: `academy`, `verification_case`.

설계 메모:

- 최초 인증(`INITIAL`)과 반려 후 재신청(`REAPPLICATION`)은 각각 1차부터 시작합니다. 승인 후 주요 정보 수정은 [학원 저장](01-academy-draft.md)에서 재검수(`REVERIFICATION`) 1차를 자동 접수합니다. 어떤 유형이든 보완하면 기존 유형을 이어갑니다.
- `verification_case` 한 줄은 신청 한 회차입니다. 첫 신청은 `round_no = 1`이고 `root_case_id`가 자기 자신을 가리킵니다. 보완 요청 뒤 다시 신청하면 같은 `root_case_id`에 회차를 하나 올린 새 줄을 만들며, 이전 회차의 심사자·사유는 지우지 않습니다.
- 사업자등록번호·대표자 이름·개업일자 세 가지가 국세청 사업자등록 정보와 일치하는지를 중심으로 확인합니다. 사업자등록번호는 공개된 경우가 많아 번호만으로는 다른 학원을 사칭할 수 있으므로 세 값을 함께 받습니다. 처음에는 운영자가 직접 조회하고, 필요하면 나중에 서버가 국세청 조회 서비스를 호출하도록 바꿉니다.
- 서류 파일을 받지 않으므로 파일 저장소가 필요 없습니다. `verification_file` 테이블은 ERD에서 삭제했습니다. 나중에 서류가 필요해지면 다시 추가합니다.
- 같은 신청을 중복으로 내거나 접수 중 학원 정보가 바뀌는 상황을 검사해야 합니다. `verification_case.subject_version`에는 신청 당시의 `academy.verification_version`을 기록합니다.
- 사업자등록번호·대표자 이름·개업일자는 추천 상대나 다른 원장이 조회하는 정보가 아닙니다. 신청자와 권한 있는 운영자의 접근 범위를 별도로 검사합니다.
- 확정(2026-12-16): 신청 회차별 입력값은 `verification_case.submitted_snapshot`에 사본으로 보존합니다. 운영 화면은 이 사본을 회차끼리 비교해 어떤 값이 바뀌었는지 보여 줍니다. 이후 학원 정보를 고쳐도 사본은 바뀌지 않으며, 신청자 본인과 운영자만 볼 수 있습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor academyOwner as 원장
    participant webApp as 웹 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    academyOwner->>webApp: 학원 정보 확인 후 인증 신청
    webApp->>backend: 학원 인증 신청 전달
    backend->>postgres: 학원 소유자와 현재 검수 정보 버전 및 이전 회차 조회
    postgres-->>backend: 학원 정보와 버전 및 신청 회차
    backend->>backend: 필수 정보와 형식 및 버전 일치 검사
    backend->>postgres: 새 신청 회차와 입력값 사본 및 대기 상태 함께 저장
    postgres-->>backend: 저장 완료
    backend-->>webApp: 인증 신청 접수 결과
    webApp-->>academyOwner: 검수 대기 상태 표시
```

</details>
