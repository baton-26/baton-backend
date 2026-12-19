# 07. 비밀번호 재설정 요청

[전체 목차](../README.md)

목적: 이메일 로그인 회원에게 일회성 비밀번호 재설정 링크를 발송합니다.

<!-- rendered-sequence -->
![07. 비밀번호 재설정 요청](./images/07-password-reset-request.svg)

[그림 크게 보기](./images/07-password-reset-request.svg)

## 흐름 설명

1. 사용자가 이메일을 입력하면 백엔드는 해당 EMAIL 로그인 수단이 재설정 가능한 상태인지 확인합니다.
2. 대상 회원이 있으면 비밀번호 재설정 목적의 인증 요청을 만들고 토큰의 해시를 저장합니다.
3. DB 저장 후 등록된 이메일로 재설정 링크를 보냅니다. 화면에는 회원 존재 여부를 드러내지 않는 동일한 접수 안내를 제공합니다.

## 설계 메모

- 관련 테이블: `auth_identity`, `account`, `auth_challenge`.
- 확정 범위: 재설정 요청은 대상 EMAIL 로그인 수단과 같은 회원에 연결합니다. 소셜 계정에 이메일 비밀번호를 새로 만들어 주는 기능이 아닙니다.
- 이 그림은 발송 대상 회원이 있는 정상 경로입니다. 대상이 없거나 재설정할 수 없으면 링크를 발송하지 않고 동일한 안내를 반환합니다.
- 확정 범위: 이메일 링크 방식입니다. 내 계정의 "비밀번호 재설정 메일 보내기"도 이 흐름을 탑니다. 이 버튼은 이메일로 가입한 회원에게만 보입니다.
- 확정 범위(2026-12-18): 재설정 링크는 30분 동안 유효합니다. 화면에는 유효 시간을 숫자로 적지 않습니다.
- 재설정 메일은 1분 1회, 최근 24시간 5회로 제한합니다. 재설정에 성공한 시점에 같은 로그인 수단의 다른 재설정 링크도 만료됩니다. 발송 실패 시 다시 요청할 수 있습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 비밀번호 찾기 화면
    participant authFlow as 바톤 인증 처리
    participant mainDb as PostgreSQL
    participant mailSender as 이메일 발송 서비스
    webClient->>authFlow: 가입 이메일 제출
    authFlow->>mainDb: 이메일 로그인 수단과 회원 상태 조회
    mainDb-->>authFlow: 재설정 가능한 이메일 회원
    authFlow->>authFlow: 일회성 토큰과 검증용 해시 생성
    authFlow->>mainDb: 재설정 인증 요청 저장
    mainDb-->>authFlow: DB 저장 완료
    authFlow->>mailSender: 재설정 링크 발송 요청
    mailSender-->>authFlow: 재설정 메일 발송 접수 결과
    authFlow-->>webClient: 동일한 요청 접수 안내
```

</details>
