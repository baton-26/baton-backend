# 09-2. 변경한 연락처 인증 완료

[전체 목차](../README.md)

> **첫 버전 범위 밖입니다.** 출시 버전에서는 문자 인증을 하지 않습니다. `account.phone_verified_at`은 비워 두며 정보 공개 자격 검사에 쓰지 않습니다. 아래는 나중에 문자 인증을 넣을 때 참고할 흐름입니다.

목적: 변경한 연락처로 받은 인증번호를 검증하고 해당 번호의 소유 확인을 완료합니다.

<!-- rendered-sequence -->
![09-2. 변경한 연락처 인증 완료](./images/09b-phone-verification.svg)

[그림 크게 보기](./images/09b-phone-verification.svg)

## 흐름 설명

1. 사용자가 받은 인증번호를 제출하면 백엔드는 본인에게 발급된 연락처 확인 요청인지 확인합니다.
2. 인증 대상 번호가 현재 저장된 번호와 같은지, 요청이 만료·무효화·사용 완료되지 않았는지와 실패 횟수 제한을 검사합니다.
3. 인증에 성공하면 요청 소비와 `phone_verified_at` 기록을 함께 저장합니다. 개인정보 변경으로 끝난 과거 공개 동의를 자동으로 되살리지는 않습니다.

## 설계 메모

- 관련 테이블: `auth_challenge`, `account`. 개인정보 공개는 이후에도 `disclosure_consent` 등 현재 권한 조건을 따릅니다.
- 확정 범위: 인증번호 원문을 DB에 보관하지 않고 검증용 해시와 실패 횟수를 관리합니다. 이전 번호로 발급된 요청으로 새 번호를 인증할 수 없습니다.
- 구현 제안: 인증 실패 시 실패 횟수를 증가시키고 제한을 초과하면 요청을 무효화합니다. 번호 길이, 만료 시간, 재발송 제한은 미정입니다.
- 이 흐름은 앞 문서의 '새 번호를 미인증 상태로 먼저 저장'하는 제안에 대응합니다. 번호 교체 방식이 달라지면 두 흐름을 함께 조정해야 합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 연락처 인증 화면
    participant profileFlow as 바톤 회원정보 처리
    participant mainDb as PostgreSQL
    webClient->>profileFlow: 인증 요청 ID와 인증번호 제출
    profileFlow->>mainDb: 본인 인증 요청과 현재 연락처 잠금 조회
    mainDb-->>profileFlow: 인증 대상·해시·만료·실패 횟수
    profileFlow->>profileFlow: 목적·대상 번호·인증번호 검사
    profileFlow->>mainDb: 인증 요청 소비와 연락처 인증 시각 저장
    mainDb-->>profileFlow: DB 트랜잭션 완료
    profileFlow-->>webClient: 연락처 인증 완료 안내
```

</details>
