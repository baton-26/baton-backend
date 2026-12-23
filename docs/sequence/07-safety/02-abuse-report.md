# 07-02. 신고 접수

[전체 목차](../README.md) · [API 명세](../../safety-api.md)

```mermaid
sequenceDiagram
    autonumber
    participant U as 매칭 당사자
    participant S as 신고 접수
    participant M as 매칭 조회
    participant D as PostgreSQL
    U->>S: 요청 ID, 매칭, 회차, 대상 구분, 유형, 사유
    S->>D: 회원과 요청 ID별 중복 확인
    alt 동일 요청 재시도
        S-->>U: 기존 접수 번호
    else 신규 신고
        S->>M: 매칭 참여 여부와 회차 소속 검사
        M-->>S: 대상과 해당 회차의 익명 표시 항목
        S->>D: 연도별 번호 발급, 신고와 사본 및 감사 기록 저장
        S-->>U: 접수 번호
    end
```

## 흐름 설명

1. 신고자는 자신이 참여한 매칭의 회차를 지정합니다. 서버가 공고 또는 상대 계정을 고릅니다. 대상 ID, 파일, 임의의 사본은 받지 않습니다.
2. 현재 공고·프로필이 바뀌어도 회차에 저장한 익명 조건과 버전을 사용합니다. 연락처, 장소, 상대 응답을 사본에 넣지 않습니다.
3. 동일 키로 다른 내용을 보낼 수 없습니다. 접수만으로 상대에게 알리거나 차단·제재하지 않습니다. 이후 [운영자가 검토](03-sanction-review.md)합니다.
