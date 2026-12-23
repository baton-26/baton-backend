# 학원 인증 심사와 결과 안내

[시퀀스 문서 목차](../README.md)

운영자가 입력된 정보를 확인한 뒤 승인, 보완 요청 또는 반려 결과를 저장하는 구현 계획입니다.

<!-- rendered-sequence -->
![학원 인증 심사와 결과 안내](./images/03-academy-verification-review.svg)

[그림 크게 보기](./images/03-academy-verification-review.svg)

1. 운영자는 자신에게 허용된 검수 건의 입력 정보를 신청 회차별로 열람하고(회차별 값은 `verification_case.submitted_snapshot`에 보존한 사본), 사업자등록번호·대표자 이름·개업일자를 국세청 조회 결과와 대조합니다. 검수 화면은 학원명과 연락처를 보여 주는 예외 화면이며 열람을 감사 기록에 남깁니다.
2. 운영자는 체크리스트 세 항목(학원 기본정보, 사업자 정보, 담당자 운영 권한)을 표시하고 승인, 보완 요청, 반려 가운데 하나와 판단 사유를 입력합니다. 백엔드는 심사 권한과 현재 신청 상태를 다시 검사하며, 신청 후 학원의 `verification_version`이 바뀌었다면 과거 신청으로 현재 정보를 승인하지 않습니다.
3. 검수 결과·심사자·심사 시각·사유와 체크 결과를 기록하고 학원의 인증 상태를 함께 변경합니다. 원장이 확인할 결과 알림도 저장합니다.
4. 승인된 학원은 모집을 시작할 수 있습니다. 보완 요청을 받은 원장은 사유를 확인하고 정보를 고친 뒤 [다시 신청](02-academy-verification-submit.md)합니다.

관련 테이블: `academy`, `verification_case`, `account`, `notification`, `audit_event`.

설계 메모:

- 검수 목록·상세·이력에 [신청 유형과 회차](../../academy-api.md#신청-유형과-회차)를 함께 표시합니다. 심사 결과를 저장해도 해당 회차의 신청 유형은 유지합니다. 반려 후 다시 접수하면 새 묶음의 1차가 됩니다.
- 체크리스트 결과(`check_basic_info`, `check_business`, `check_authority`)와 내부 기록(`internal_note`)은 운영자만 보는 내부 검수 자료입니다. 원장에게는 판단 사유(`reason`)와 인증 상태만 보여 줍니다. 체크를 모두 표시했다고 자동으로 승인되지 않으며 승인 결정을 따로 기록합니다.
- 체크리스트 기준: 학원 기본정보(학원명과 소재 지역이 신청 내용과 일치), 사업자 정보(사업자등록번호·대표자 이름·개업일자가 국세청 정보와 일치), 담당자 운영 권한(신청자가 이 학원의 운영자인지. 필요하면 학원 대표 번호로 확인). 서류 증빙은 받지 않습니다.
- 심사 상태는 검수 대기 / 승인 / 보완 요청 / 반려이고, 학원의 인증 상태는 미제출 / 인증 대기 / 보완 요청 / 인증 완료 / 반려입니다.
- 초기 무료 운영에서는 학원이 승인되고 필수 구인 조건이 갖춰지면 결제 없이 모집을 시작할 수 있습니다.
- `verification_case`에는 강사 본인·경력 검수를 위한 칸도 남겨 두었습니다. 첫 버전의 화면은 학원 인증만 다루며, 강사 프로필에는 "경력 미확인"으로 표시합니다. 강사 이력서 제출을 경력 인증으로 취급하지 않습니다.
- 다시 검수받던 학원이 승인되면 멈춰 두었던 새 추천을 이어 갑니다. 다시 검수받는 동안에도 모집 중 공고의 상태는 바꾸지 않습니다.
- 운영자의 심사와 원장의 재신청이 겹치면 `verification_case.row_version`(잠금 버전)이 달라 나중 저장을 거절합니다.
- 알림 외부 전송은 저장 완료 이후 처리합니다. 전송 실패 때문에 이미 확정한 심사 결과를 취소하지 않습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor operatorUser as 운영자
    participant adminWeb as 운영 화면
    participant backend as 바톤 백엔드
    participant postgres as PostgreSQL
    operatorUser->>adminWeb: 입력 정보를 국세청 조회 결과와 대조하고 체크 결과와 결정 입력
    adminWeb->>backend: 검수 ID와 결정 및 사유와 내부 기록 전달
    backend->>postgres: 운영 권한과 검수 대상 및 현재 정보 버전 조회
    postgres-->>backend: 검수 상태와 학원 정보 버전
    backend->>backend: 심사 가능 상태와 신청 버전 일치 검사
    backend->>postgres: 심사 결과와 체크 결과 및 학원 인증 상태와 알림 함께 저장
    postgres-->>backend: 저장 완료
    backend-->>adminWeb: 처리한 검수 결과 반환
    adminWeb-->>operatorUser: 승인이나 보완 요청 또는 반려 처리 완료 표시
```

</details>
