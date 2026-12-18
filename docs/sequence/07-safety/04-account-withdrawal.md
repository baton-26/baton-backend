# 07-04. 회원 탈퇴와 접근 중단

[전체 목차](../README.md)

회원의 탈퇴 요청을 처리하고 이후 로그인을 차단합니다. 개인정보 즉시 전부 삭제와는 구분합니다.

<!-- rendered-sequence -->
![07-04. 회원 탈퇴와 접근 중단](./images/04-account-withdrawal.svg)

[그림 크게 보기](./images/04-account-withdrawal.svg)

## 흐름 설명

1. 본인 확인 후 탈퇴 요청을 접수합니다.
2. 진행 중인 면접·결제·적립금 등 정리할 업무를 확인합니다.
3. 탈퇴 상태와 신규 활동 중단, 관련 정보 공개 동의 종료를 함께 기록합니다.
4. 탈퇴 상태가 저장되면 요청과 토큰 재발급의 회원 상태 검사에서 바로 거절됩니다. 탈퇴를 처리한 기기의 로그인 기록과 토큰 쿠키는 함께 지웁니다.

## 설계 메모

- 관련 테이블: `account`, `instructor_profile`, `job_request`, `job_event`, `disclosure_consent`, `audit_event`. 역할에 해당하는 상태만 정리합니다.
- **정책 미정:** 진행 중 면접의 취소 주체·통지, 적립금 소멸·잔여 결제, 개인정보와 거래 기록의 보관·삭제 시점. 그림은 정리 기준을 충족한 요청의 설계안입니다.
- 탈퇴를 이유로 결제·면접·신고 기록을 무조건 연쇄 삭제하지 않습니다. `withdrawn_at`과 개인정보 삭제 완료를 나타내는 `erased_at`은 서로 다릅니다.
- Redis 로그인 기록 삭제가 실패해도 DB의 탈퇴 상태 검사로 접근을 막습니다. 다른 기기에 남은 기록은 쓸 수 없고 만료되면 사라집니다. 보관 기간이나 삭제 날짜를 이 문서에서 임의로 확정하지 않습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant user as 회원
    participant account as 회원 처리
    participant db as PostgreSQL
    participant redis as Redis
    user->>account: 본인 확인 후 탈퇴 요청
    account->>db: 회원과 진행 중 업무 조회
    db-->>account: 매칭과 결제 처리 상태
    account->>account: 탈퇴 전 처리 기준 확인
    account->>db: 탈퇴 상태와 구직 중단 저장
    account->>db: 관련 구인 상태와 공개 동의 정리
    db-->>account: 동일 트랜잭션 저장 완료
    account->>redis: 현재 기기의 로그인 기록 삭제
    redis-->>account: 삭제 결과
    account-->>user: 탈퇴 처리 결과와 안내
```

</details>
