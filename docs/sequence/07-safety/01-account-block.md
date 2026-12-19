# 07-01. 상대 회원 차단

[전체 목차](../README.md)

회원이 상대를 차단하고 관련 정보 공개를 중단하는 흐름입니다.

<!-- rendered-sequence -->
![07-01. 상대 회원 차단](./images/01-account-block.svg)

[그림 크게 보기](./images/01-account-block.svg)

## 흐름 설명

1. 로그인한 회원이 차단할 상대를 지정합니다.
2. 서버가 본인 차단과 중복 차단을 검사합니다.
3. 차단 기록과 관련 정보 공개 동의 종료를 함께 저장합니다.
4. 이후 추천 생성과 개인정보 조회에서 양방향 차단 여부를 확인합니다.

## 설계 메모

- 관련 테이블: `account_block`, `disclosure_consent`, `audit_event`. 차단 해제 시 과거 공개 동의를 자동 복구하지 않습니다.
- 상대는 정보 공개 전까지 익명이므로, 회원은 매칭 화면에서 그 매칭의 상대를 차단합니다. 서버가 매칭 번호로 상대 회원을 찾으며 상대의 회원 식별자를 화면에 내려보내지 않습니다.
- 차단한 상대와 진행 중인 매칭을 바로 종료할지, 그때 상대 화면에 어떤 문구를 보여 줄지는 아직 정하지 않았습니다. 종료한다면 사유는 `RESTRICTED`로 남깁니다.
- 이미 화면에서 보거나 별도로 저장한 정보를 회수할 수는 없습니다. 여기서 중단하는 것은 이후의 서버 열람 허용입니다.
- 차단만으로 결제 취소·적립금 지급·면접 진행 기록 변경을 자동 실행하지 않습니다.
- 계정 화면의 "차단·신고" 탭은 아직 디자인이 없어 차단 목록 조회와 해제 흐름은 다루지 않았습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant user as 회원
    participant safety as 보호 처리
    participant db as PostgreSQL
    user->>safety: 상대 회원 차단 요청
    safety->>db: 본인과 대상의 상태 조회
    db-->>safety: 대상과 기존 차단 상태
    safety->>safety: 본인 차단과 중복 요청 검사
    safety->>db: 활성 차단 기록
    safety->>db: 관련 현재 공개 동의 종료
    safety->>db: 공개 중단 감사 기록
    db-->>safety: 동일 트랜잭션 저장 완료
    safety-->>user: 차단 완료
```

</details>
