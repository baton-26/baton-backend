# 06. 현재 기기 로그아웃

[전체 목차](../README.md)

목적: 현재 기기의 로그인 기록을 지워 그 기기의 로그인을 끝냅니다.

<!-- rendered-sequence -->
![06. 현재 기기 로그아웃](./images/06-logout.svg)

[그림 크게 보기](./images/06-logout.svg)

## 흐름 설명

1. 사용자가 로그아웃을 요청하면 백엔드는 access 토큰에서 `sid`를 확인합니다.
2. Redis에서 해당 `sid`의 로그인 기록을 지웁니다. 남아 있는 access 토큰은 요청마다 하는 `sid` 검사에서 바로 거절됩니다.
3. 삭제에 성공했거나 해당 기록이 이미 없으면 브라우저의 토큰 쿠키도 만료시킵니다. 회원이나 로그인 수단 자체를 삭제하는 작업은 아닙니다.

## 설계 메모

- 관련 저장소: Redis. 일반 로그아웃 때문에 `account`나 `auth_identity`를 삭제하지 않습니다.
- 확정 범위: 이 다이어그램은 현재 기기 로그아웃입니다. 회원별 `sid` 목록은 두지 않습니다. 모든 기기의 로그인을 끊어야 할 때는 `auth_identity.credential_version`을 올립니다(비밀번호를 바꾸면 자동으로 올라갑니다).
- Redis 삭제 요청이 일시 장애로 실패하면 `503`으로 알립니다. 서버 로그아웃 완료로 표시하지 않고 재시도할 수 있게 합니다. 재시작 등으로 이미 기록이 사라졌다면 이전 토큰은 쓸 수 없습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant webClient as 웹 화면
    participant authFlow as 바톤 인증 처리
    participant loginStore as Redis 로그인 기록
    webClient->>authFlow: 로그아웃 요청
    authFlow->>authFlow: 토큰의 sid와 CSRF 확인
    authFlow->>loginStore: 해당 sid 로그인 기록 삭제
    alt 삭제 완료 또는 기록이 이미 없음
        loginStore-->>authFlow: 로그인 기록 없음
        authFlow-->>webClient: 토큰 쿠키 만료와 로그아웃 안내
    else Redis 접근 실패
        authFlow-->>webClient: 503 쿠키 유지 및 로그아웃 재시도 안내
    end
```

</details>
