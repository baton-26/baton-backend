# 05-2. 토큰 재발급과 재사용 감지

[전체 목차](../README.md)

refresh 토큰을 한 번씩 교체하고, 중복 요청과 재사용 의심, Redis 장애를 구분합니다.

<!-- rendered-sequence -->
![05-2. 토큰 재발급과 재사용 감지](./images/05b-token-refresh.svg)

[그림 크게 보기](./images/05b-token-refresh.svg)

## 흐름 설명

1. access 토큰이 만료되면 화면은 refresh 토큰으로 재발급을 요청합니다. refresh 토큰은 `sid`와 난수로 이루어져 있어 백엔드는 `sid`로 Redis 로그인 기록을 찾습니다.
2. Redis에서 로그인 기록을 조회하지 못하면 재시도를 안내합니다. 조회에 성공했지만 기록이 없으면 재로그인을 안내합니다. 제출된 토큰의 해시가 기록의 현재 해시와 같으면 회원 상태와 `credential_version`을 확인한 뒤 새 refresh 토큰으로 교체합니다. 현재 해시를 직전 해시로 옮기고 새 해시를 넣는 작업은 "현재 값이 그대로일 때만 바꾸기"로 한 번에 처리합니다.
3. 직전 해시와 같은 토큰이 유예 시간(10초) 안에 오면 같은 화면의 중복 요청으로 보고 거절만 합니다. 유예 시간이 지난 뒤에 오면 탈취를 의심해 그 `sid` 기록을 지웁니다. 더 오래된 토큰은 거절만 합니다.

## 설계 메모

- 관련 저장소: Redis 로그인 기록. 관련 테이블: `account`, `auth_identity`. 정지 기록(`account_sanction`)은 `account`가 직접 읽지 않고 [보호된 기능 요청](05-session-request.md)의 정지 확인과 같은 기준으로 `SuspensionQuery`를 거칩니다.
- 확정 범위: refresh 토큰은 쓸 때마다 바꿉니다. Redis에는 현재·직전 해시 두 개만 두며 쓴 토큰을 모두 보관하지 않습니다.
- Redis에 접근할 수 없으면 재발급을 중단하고 `503 SERVICE_UNAVAILABLE`을 반환합니다. 쿠키는 유지합니다. 정상 조회 결과 기록이 없으면 `401 AUTH_LOGIN_REQUIRED`로 재로그인을 안내합니다. 어느 경우에도 재발급 요청으로 로그인 기록을 다시 만들지 않습니다.
- 확정 범위: 로그인 당시 `credential_version`이 현재 값과 다르면(비밀번호 변경) 재발급하지 않고 기록을 지웁니다.
- 확정 범위(2026-12-16): 유예 시간은 10초입니다. 로그인 기록은 웹이 미사용 14일·최대 30일, 앱이 미사용 30일·최대 90일까지 유지합니다. 재발급은 브라우저(또는 앱)에서만 요청하며 서버가 화면을 미리 그리는 중(SSR)에는 하지 않습니다.
- [Redis 운영 정책](../../infrastructure.md#5-데이터-보존과-복구)에 따라 Redis는 메모리만 사용합니다. 재시작 후에는 이전 로그인 기록을 복원하지 않습니다.
- 10초 유예는 중복 요청으로 정상 로그인까지 삭제하는 일을 줄입니다. 새 토큰을 다시 내려주지는 않으므로 교체 후 응답이 유실되면 해당 기기에서 재로그인이 필요할 수 있습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 웹 화면
    participant authFlow as 바톤 인증 처리
    participant loginStore as Redis
    participant mainDb as PostgreSQL
    webClient->>authFlow: refresh 토큰으로 재발급 요청
    authFlow->>loginStore: sid로 로그인 기록 조회
    alt Redis 접근 실패
        authFlow-->>webClient: 503 쿠키 유지 및 재시도 안내
    else 기록 없음
        authFlow-->>webClient: 401 다시 로그인
    else 현재 해시와 일치
        authFlow->>mainDb: 회원 상태와 자격 증명 버전 확인
        alt 이용 가능하고 버전 일치
            authFlow->>loginStore: 현재 값이 같을 때만 해시를 한 번에 교체
            alt 교체 성공
                authFlow-->>webClient: 새 access 토큰과 refresh 토큰
            else Redis 접근 실패
                authFlow-->>webClient: 503 쿠키 유지
            else 이미 교체되거나 삭제됨
                authFlow->>authFlow: 최신 기록 기준으로 중복 또는 만료 판정
                authFlow-->>webClient: 재발급 거절
            end
        else 자격 증명 버전 불일치
            authFlow->>loginStore: 해당 기기 기록 삭제
            authFlow-->>webClient: 다시 로그인
        else 이용 제한
            authFlow-->>webClient: 재발급 거절
        end
    else 직전 해시가 유예 시간 뒤에 다시 도착
        authFlow->>loginStore: 해당 기기 기록 삭제
        authFlow-->>webClient: 다시 로그인
    else 유예 중 중복 또는 그 밖의 불일치
        authFlow-->>webClient: 기록 삭제 없이 거절
    end
```

</details>
