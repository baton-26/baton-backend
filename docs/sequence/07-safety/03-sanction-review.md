# 07-03. 신고 검토와 조치

[전체 목차](../README.md)

운영자가 근거를 확인한 뒤 처리 결정을 기록하는 흐름입니다. 조치 수준이 계정 정지이면 계정 제재까지 함께 처리합니다. 그림은 정지까지 가는 경우를 그렸습니다.

<!-- rendered-sequence -->
![07-03. 신고 검토와 조치](./images/03-sanction-review.svg)

[그림 크게 보기](./images/03-sanction-review.svg)

## 흐름 설명

1. 운영자가 신고 내용, 신고 당시 표시된 내용(`reported_snapshot`), 관련 매칭 진행 이력을 검토하고 조치 수준, 처리 근거, 신고자에게 전달할 결과, 내부 기록을 입력합니다.
2. 처리 결정과 처리자·완료 시각을 신고에 저장합니다. 정지처럼 계정에 적용하는 제재이면 회원 제재·계정 상태·공개 동의 종료·처리 기록을 DB에 함께 저장합니다.
3. 정지한 경우 로그인 기록을 따로 지우지 않습니다. 요청과 토큰 재발급 때마다 회원 상태를 검사하므로, 저장이 커밋되는 순간부터 정지된 계정의 접근이 막힙니다.
4. 이후 요청에서도 현재 회원 상태를 검사해 정지된 계정의 접근을 막습니다. 신고자에게는 "신고자에게 전달할 결과"만 알립니다.

## 설계 메모

- 관련 테이블: `abuse_report`(`action_level`, `resolution`, `reporter_reply`, `internal_note`, `status`), `account_sanction`, `account`, `disclosure_consent`, `audit_event`, `notification`.
- 조치 수준의 선택 목록은 아직 정하지 않았습니다. 화면에서는 "주의 안내"만 확인했습니다. 경고와 정지는 `account_sanction`에 따로 기록하고, 그보다 가벼운 조치는 신고에만 남깁니다.
- 처리 근거와 내부 기록은 운영자만 봅니다. 신고자에게는 전달용 문구만, 신고 대상에게는 필요한 안내만 보내며 신고자가 누구인지 알리지 않습니다.
- 정지된 회원과 진행 중인 매칭을 어떻게 끝낼지와 상대 화면의 문구는 아직 정하지 않았습니다. 종료한다면 사유는 `RESTRICTED`로 남깁니다.
- 정지는 `credential_version`을 올리지 않습니다. 회원 상태 검사로 막으며, 정지가 풀려도 기존 로그인 기록이 남아 있고 유효해야 로그인이 이어집니다.
- 정지는 저장하는 즉시 시작합니다(2026-12-17 확정). `account_sanction.starts_at`에는 정지를 건 시각을 넣고 미래 시각을 넣지 않습니다. 기간이 끝났거나 조기 해제된 뒤에는 요청을 처리할 때 `account`가 [정지 확인](../01-auth/05-session-request.md)으로 유효한 정지가 없음을 확인하고 회원 상태를 정상으로 고칩니다. 정기 작업에 기대지 않습니다.
- 제재가 끝나거나 해제되어도 과거 정보 공개 동의를 자동 복구하지 않습니다. 공개 동의는 당사자가 다시 해야 합니다.
- 제재 권한·기준·이의 제기·결제에 미치는 영향은 운영 정책으로 확정해야 합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant operator as 운영자
    participant safety as 제재 처리
    participant db as PostgreSQL
    operator->>safety: 조치 수준과 처리 근거 및 전달 결과와 내부 기록 제출
    safety->>db: 운영 권한과 신고 근거 조회
    db-->>safety: 회원 상태와 검토 자료
    safety->>safety: 조치 수준과 제재 기간 검사
    safety->>db: 신고 처리 결정과 처리 완료 저장
    safety->>db: 정지이면 제재와 계정 이용 상태 저장
    safety->>db: 공개 동의 종료와 처리 이력 및 신고자 알림 저장
    db-->>safety: 동일 트랜잭션 저장 완료
    safety-->>operator: 처리 결과
```

</details>
