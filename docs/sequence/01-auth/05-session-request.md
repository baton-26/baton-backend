# 05. 로그인 후 보호된 기능 요청

[전체 목차](../README.md)

목적: access 토큰, 현재 회원 상태, Redis 로그인 기록을 확인한 뒤 요청한 기능의 실행을 허용합니다.

<!-- rendered-sequence -->
![05. 로그인 후 보호된 기능 요청](./images/05-session-request.svg)

[그림 크게 보기](./images/05-session-request.svg)

## 흐름 설명

1. 웹 화면은 로그인 때 받은 access 토큰 쿠키를 함께 전송합니다(앱은 Authorization 헤더). 백엔드는 JWT의 서명·만료·발급자·대상을 검증합니다.
2. PostgreSQL에서 회원의 현재 상태와 `auth_identity.credential_version`을 확인합니다. 상태가 `SUSPENDED`이면 지금 유효한 정지가 있는지 확인하고, 있으면 거절합니다. 토큰의 `credential_version`이 현재 값과 다르면 거절합니다. 이어 Redis에서 토큰의 `sid` 로그인 기록이 살아 있는지 확인합니다.
3. 요청한 공고의 소유자 등 기능별 권한까지 확인한 뒤 업무 처리를 실행합니다. 개인정보 공개 기능에는 별도로 현재 양측 동의와 일정 조건 검사가 필요합니다.

## 설계 메모

- 관련 테이블: `account`, `auth_identity`, 요청 기능에 해당하는 업무 테이블. 정지 기록(`account_sanction`)은 `safety` 모듈의 테이블이라 `account`가 직접 읽지 않고 아래 정지 확인을 거칩니다. 로그인 기록은 Redis에 있습니다.
- 확정 범위: 요청마다 ① JWT 서명·만료 ② 회원 상태와 `credential_version` ③ Redis의 `sid` 기록 ④ 기능 권한을 차례로 검사합니다. 그래서 로그아웃·비밀번호 변경·정지·탈퇴가 access 토큰의 남은 유효 시간을 기다리지 않고 바로 반영됩니다.
- 확정 범위: `credential_version`은 비밀번호를 바꿀 때만 올립니다. 정지·탈퇴는 회원 상태 검사로 막으며, 정지가 풀리면 기존 기기의 기록이 남아 있고 유효할 때만 로그인이 이어집니다.
- 확정 범위(2026-12-17, 정지 확인): `account.status`가 `SUSPENDED`이면 `account.api`의 `SuspensionQuery`로 지금 유효한 정지가 있는지 확인합니다(구현은 `safety`). 유효한 정지는 종류가 정지(`SUSPENSION`)이고 조기 해제되지 않았으며 예정 종료 시각이 없거나 아직 지나지 않은 기록입니다. 있으면 `403 ACCOUNT_SUSPENDED`로 요청을 거절합니다. 정지 이력 자체가 누락된 계정도 자동으로 열지 않습니다. 없으면 `account`가 상태를 `ACTIVE`로 고치고 계속 진행합니다. 아직 `SUSPENDED`일 때만 고치며, 다른 요청이 먼저 고쳤으면 오류 없이 진행합니다. 정지는 항상 즉시 시작합니다. [로그인](03-email-login.md), [소셜 로그인](04-social-login.md), [토큰 재발급](05b-token-refresh.md)에도 같은 기준을 씁니다. `safety`는 정지 여부에 답만 하고 회원 상태를 고치지 않습니다.
- Redis에 접근하지 못하면 보호 요청을 실행하지 않고 `503 SERVICE_UNAVAILABLE`로 응답합니다. 쿠키를 유지하고 로그인을 강요하지 않습니다. 정상 조회했지만 `sid` 기록이 없으면 `401 AUTH_LOGIN_REQUIRED`로 응답합니다. Redis·EC2 재시작 시 기존 기기는 모두 다시 로그인합니다.
- 구현 제안: 로그인 검사는 한 곳(공통 필터)에서 처리합니다. 캐시를 도입한다면 정지·탈퇴·비밀번호 변경의 즉시 반영 방법을 먼저 정해야 합니다. 인증된 응답은 공유 캐시에 저장하지 않게 합니다.
- access 토큰이 만료되면 [토큰 재발급](05b-token-refresh.md)을 거칩니다. 쿠키를 쓰는 웹의 상태 변경 요청에는 CSRF 검사를 적용합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 웹 화면
    participant accessFlow as 바톤 접근 확인
    participant mainDb as PostgreSQL
    participant loginStore as Redis
    webClient->>accessFlow: access 토큰과 기능 요청
    accessFlow->>accessFlow: JWT 서명·만료·발급자·대상 검증
    alt 서명 등은 유효하고 기한만 만료
        accessFlow-->>webClient: 만료 안내 및 재발급 한 번 요청
    else 유효한 토큰
        accessFlow->>mainDb: 회원 상태와 자격 증명 버전 확인
        alt 이용 제한 또는 버전 불일치
            accessFlow-->>webClient: 요청 거절
        else 회원 상태와 버전 유효
            accessFlow->>loginStore: 기기별 로그인 기록 조회
            alt Redis 접근 실패
                accessFlow-->>webClient: 503 쿠키 유지 및 재시도 안내
            else 정상 조회했으나 기록 없음
                accessFlow-->>webClient: 401 다시 로그인
            else 유효한 로그인 기록
                accessFlow->>accessFlow: 역할·본인 소유·기능 권한 검사
                accessFlow-->>webClient: 권한에 따른 처리 결과
            end
        end
    else 유효하지 않은 토큰
        accessFlow-->>webClient: 인증 거절
    end
```

</details>
