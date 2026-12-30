# 04. 소셜 로그인

[전체 목차](../README.md) · [웹 API](../../social-login-api.md)

소셜 로그인 결과를 확인해 기존 회원은 로그인시키고 신규 사용자는 가입 단계로 안내합니다.

<!-- rendered-sequence -->
![04. 소셜 로그인](./images/04-social-login.svg)

[그림 크게 보기](./images/04-social-login.svg)

## 흐름 설명

1. 사용자는 바톤에서 활성화한 구글·카카오·네이버 로그인을 선택하고 인증을 마친 뒤 바톤으로 돌아옵니다. 백엔드는 복귀 요청과 제공자의 회원 식별자를 검증합니다.
   - 사용자가 동의를 취소하면 서버가 브라우저와 일회용 요청을 먼저 확인합니다. 확인된 취소는 `cancelled`, 만료·재사용 등은 `failed`로 [바톤 인증 화면](../../social-login-api.md#2-제공자에서-돌아올-때)에 돌아옵니다. 이때 인증 쿠키를 발급하거나 지우지 않습니다.
2. 같은 제공자와 회원 식별자로 등록된 계정이 있으면 이용 상태를 확인합니다. 정지는 [보호된 기능 요청](05-session-request.md)의 정지 확인과 같은 기준으로 판단합니다. [이메일 로그인](03-email-login.md)과 같이 Redis에 로그인 기록을 저장한 뒤 토큰을 전달합니다.
3. 등록되지 않은 제공자 계정이면 가입 허용 설정을 확인합니다. 가입이 열려 있으면 검증 결과를 Redis에 10분간 보관하고 [소셜 신규 가입 완료](04b-social-signup.md)로 이동합니다. 기존 회원이 탈퇴·제재 등으로 제한된 경우에는 신규 가입 분기로 우회시키지 않습니다.

## 설계 메모

- [탈퇴 재인증](../07-safety/04b-social-withdrawal.md)도 같은 콜백을 사용합니다. 탈퇴 요청이면 로그인과 가입 분기를 건너뛰고 최종 확인 화면으로 이동합니다.

- 관련 테이블: `auth_identity`, `account`. 정지 기록(`account_sanction`)은 `account`가 직접 읽지 않고 `SuspensionQuery`로 확인합니다. 인가 요청 정보, 가입 임시 정보, 로그인 기록은 Redis에 둡니다.
- 확정 범위: 회원당 로그인 수단은 하나입니다. 제공자가 반환한 이메일이 기존 회원과 같아도 자동 연결·통합하지 않습니다.
- 공통 구현은 Spring Security OAuth2 Client로 코드를 교환합니다. 제공자·브라우저·state에 묶인 요청은 한 번만 소비합니다. [구글 로그인](../../social-login-api.md#구글-로그인-설정과-검증), [카카오 로그인](../../social-login-api.md#카카오-로그인-설정과-검증), [네이버 로그인](../../social-login-api.md#네이버-로그인-설정과-검증)은 각각 설정을 켜면 PKCE S256과 OIDC nonce를 사용합니다. 제공자와 검증한 ID 토큰의 `sub`로 회원을 찾습니다. 네이버는 `openid`만 요청하고 프로필과 이메일을 수집하지 않습니다.
- 이메일이 없어도 가입할 수 있습니다. 카카오는 이메일 제공에 동의한 경우 사용자 정보의 `sub`를 ID 토큰과 대조하고, 사용자 정보에서 인증을 확인한 주소만 가입 시 알림에 사용합니다.
- 인가 요청 정보와 가입 임시 정보도 [Redis 메모리](../../infrastructure.md#5-데이터-보존과-복구)에 보관합니다. Redis 접근 실패 시 인증을 중단합니다. 브라우저 콜백은 `failed`로 복귀하고 일반 API에는 `503`을 반환합니다. 일회성 정보가 사라졌으면 소셜 로그인을 다시 시작합니다.
- 앱 연동 계획은 시스템 브라우저와 PKCE로 로그인하고, 바톤이 준 일회용 교환 코드를 토큰으로 바꿉니다. 토큰을 주소에 실어 보내지 않습니다.
- 신규 가입 임시 정보는 로그인 기록과 권한을 구분하며 한 번만 씁니다. 10분 안에만 사용할 수 있습니다. 이메일이 같아도 별도 계정임을 가입 화면에서 안내합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 로그인 화면
    participant authFlow as 바톤 인증 처리
    participant socialProvider as 선택한 소셜 제공자
    participant mainDb as PostgreSQL
    participant loginStore as Redis
    webClient->>authFlow: 소셜 로그인 시작
    authFlow->>loginStore: 일회성 인가 요청 정보 저장
    authFlow-->>webClient: 제공자 로그인 화면으로 이동 안내
    webClient->>socialProvider: 제공자 로그인과 동의
    socialProvider-->>webClient: 인가 코드 또는 취소·오류
    webClient->>authFlow: 브라우저 쿠키, state, 인증 결과
    authFlow->>loginStore: 시작한 요청 확인과 일회성 소비
    break 유효한 요청에서 동의 취소
        authFlow-->>webClient: 303 취소 안내 (cancelled)
    end
    break 요청 만료, 불일치 또는 제공자 오류
        authFlow-->>webClient: 303 실패 안내 (failed)
    end
    authFlow->>socialProvider: 코드 교환과 제공자 신원 확인
    socialProvider-->>authFlow: 인증 응답
    break 코드 교환 또는 신원 검증 실패
        authFlow-->>webClient: 303 실패 안내 (failed)
    end
    authFlow->>mainDb: 제공자·식별자로 회원과 이용 상태 조회
    mainDb-->>authFlow: 기존 회원 또는 미등록 결과
    alt 기존 회원이며 로그인 허용
        authFlow->>authFlow: 새 sid와 refresh 토큰 생성 및 해시 계산
        authFlow->>loginStore: 해시와 기기별 로그인 기록 저장
        alt 저장 성공
            authFlow-->>webClient: 토큰 쿠키와 로그인 결과
        else Redis 접근 실패
            authFlow-->>webClient: 303 실패 안내 (failed)
        end
    else 미가입이며 가입 허용
        authFlow->>loginStore: 가입할 신원을 10분간 저장
        alt 임시 정보 저장 성공
            authFlow-->>webClient: 역할·약관 입력 화면 안내
        else Redis 접근 실패
            authFlow-->>webClient: 303 실패 안내 (failed)
        end
    else 이용 제한 또는 신규 가입 중단
        authFlow-->>webClient: 303 실패 안내 (failed)
    end
```

</details>
