# 09. 회원 개인정보·연락처 변경

[전체 목차](../README.md)

목적: 회원의 개인정보를 변경하고 이전 정보에 대한 공개 동의를 종료합니다.

<!-- rendered-sequence -->
![09. 회원 개인정보·연락처 변경](./images/09-profile-contact-update.svg)

[그림 크게 보기](./images/09-profile-contact-update.svg)

## 흐름 설명

1. [7-5의 강사 본인 API](../../interview-api.md)에서 `GET /api/v1/accounts/me/contact`로 현재 값을 읽고, 같은 경로로 `PATCH` 요청에 성명·연락처·정보 버전을 보냅니다. 백엔드는 실제 변경된 값과 회원 상태를 확인합니다.
2. 개인정보와 `info_version`을 변경합니다. 강사의 성명·연락처는 상대에게 공개되는 정보이므로, 이 변경과 강사의 현재 공개 동의 종료를 같은 DB 트랜잭션에서 처리합니다.
3. 첫 버전에서는 문자 인증을 하지 않습니다. 새 연락처는 저장하면 바로 쓰이며, 끝난 공개 동의는 되살리지 않습니다. 다음 정보 공개 동의 화면에서 본인 연락처를 다시 보여 주고 확인받습니다.

## 설계 메모

- 관련 테이블: `account`, `disclosure_consent`, 필요 시 `audit_event`.
- 확정 범위: 개인정보 변경 시 정보 버전을 올리고 관련 현재 동의를 종료합니다(`INFO_CHANGED`). 정정했다는 이유로 이전 동의를 되살리지 않습니다.
- 확정 범위: 출시 버전에는 문자 인증이 없습니다. `account.phone_verified_at`은 비워 두고 정보 공개 자격 검사에 쓰지 않습니다. 문자 인증을 넣을 때의 흐름은 [연락처 인증](09b-phone-verification.md)에 남겨 두었습니다.
- 원장의 개인 성명·연락처는 상대에게 공개하지 않습니다. 원장이 공개하는 것은 학원에 입력한 담당자 연락처(`academy.contact`)이며, 그 변경은 [학원 정보 저장](../02-profiles/01-academy-draft.md)에서 처리합니다.
- 로그인 이메일·소셜 로그인 수단 변경 기능은 이 흐름에 포함하지 않습니다. `바톤 회원정보 처리`도 동일한 바톤 백엔드 내부 역할입니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 내 정보 화면
    participant profileFlow as 바톤 회원정보 처리
    participant mainDb as PostgreSQL
    webClient->>profileFlow: 변경할 성명·연락처 제출
    profileFlow->>mainDb: 본인 정보와 현재 이용 상태 조회
    mainDb-->>profileFlow: 현재 정보와 정보 버전
    profileFlow->>profileFlow: 변경값 검사와 실제 변경 여부 확인
    profileFlow->>mainDb: 정보 변경·정보 버전 증가·관련 공개 동의 종료 저장
    mainDb-->>profileFlow: DB 트랜잭션 완료
    profileFlow-->>webClient: 변경 결과 안내
```

</details>
