# 08. 비밀번호 재설정 완료

[전체 목차](../README.md)

목적: 유효한 재설정 요청으로 비밀번호를 바꾸고 모든 기기의 기존 로그인을 끊습니다.

<!-- rendered-sequence -->
![08. 비밀번호 재설정 완료](./images/08-password-reset-confirm.svg)

[그림 크게 보기](./images/08-password-reset-confirm.svg)

## 흐름 설명

1. 백엔드는 재설정 토큰의 해시, 목적, 대상, 만료·사용 여부와 회원 상태를 확인합니다.
2. 유효한 요청이면 새 비밀번호 해시 저장, `credential_version` 1 증가, 인증 요청 소비를 같은 DB 트랜잭션으로 처리합니다.
3. 커밋되는 순간부터 예전 `credential_version`을 담은 access 토큰과 로그인 기록은 요청·재발급 검사에서 거절됩니다. 사용자는 새 비밀번호로 다시 로그인합니다.

## 설계 메모

- 관련 테이블: `auth_challenge`, `auth_identity`, `account`.
- 확정 범위: 비밀번호를 바꾸면 `auth_identity.credential_version`을 올려 다른 기기의 로그인을 모두 끊습니다. 일회성 인증 요청은 한 번만 소비합니다.
- 확정 범위: 로그인 무효화가 DB 트랜잭션 하나로 끝납니다. 예전 방식에서 미정이던 문제(DB 변경과 Redis 세션 폐기가 따로 성공·실패하는 경우, 회원별 세션 검색과 폐기 재시도)가 없어집니다. Redis에 남은 기록은 버전이 달라 쓸 수 없고 만료되면 사라집니다.
- 확정 범위: 로그인 생성 시각과 비밀번호 변경 시각을 비교하는 방식은 동시 요청에서 틈이 생겨 쓰지 않습니다. 로그인할 때의 버전을 기록에 넣어 두고 비교합니다.
- 로그인한 상태에서 비밀번호를 바꾸는 별도 화면은 첫 버전에 없습니다. 내 계정의 "비밀번호 재설정 메일 보내기"가 [재설정 요청](07-password-reset-request.md)과 같은 흐름을 탑니다.
- 오류를 성공으로 안내하거나 만료된 재설정 요청을 재사용하지 않습니다. 완료 화면에는 "다른 기기에서는 모두 로그아웃돼요."를 안내합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 비밀번호 재설정 화면
    participant authFlow as 바톤 인증 처리
    participant mainDb as PostgreSQL
    webClient->>authFlow: 인증 요청·토큰·새 비밀번호 제출
    authFlow->>mainDb: 인증 요청과 대상 로그인 수단 잠금 조회
    mainDb-->>authFlow: 인증 해시·목적·유효 상태·회원 정보
    authFlow->>authFlow: 요청 검증과 새 비밀번호 해시 생성
    alt 유효한 요청
        authFlow->>mainDb: 비밀번호 변경·자격 증명 버전 증가·인증 요청 소비
        mainDb-->>authFlow: DB 트랜잭션 완료
        authFlow-->>webClient: 재설정 완료와 재로그인 안내
    else 만료 또는 이미 사용한 링크
        authFlow-->>webClient: 재설정 다시 요청 안내
    end
```

</details>
