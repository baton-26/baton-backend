# 07-02. 신고 접수

[전체 목차](../README.md)

회원이 추천받은 공고나 프로필의 내용을 신고하고 운영자 검토 대상으로 등록합니다.

<!-- rendered-sequence -->
![07-02. 신고 접수](./images/02-abuse-report.svg)

[그림 크게 보기](./images/02-abuse-report.svg)

## 흐름 설명

1. 회원이 매칭 화면에서 신고할 대상(공고 내용 또는 프로필 내용)과 신고 유형, 내용을 제출합니다. 상대는 익명이므로 회원은 매칭을 가리키고 실제 대상은 서버가 찾습니다.
2. 서버가 신고자가 그 매칭의 당사자인지와 대상의 존재를 확인합니다.
3. 신고 번호를 발급해 접수하면서, 신고자가 그때 화면에서 본 내용(해당 추천 회차 또는 조건 버전의 익명 항목)을 서버가 찾아 `reported_snapshot`에 보존합니다. 운영자 확인 대상으로 남기고 신고자에게는 접수 번호(`RPT-2026-0101` 형식)만 돌려줍니다.
4. 운영자가 신고를 검토하며, 접수만으로 상대를 자동 제재하지 않습니다. 신고가 접수되었다는 사실을 상대에게 알리지 않습니다.

## 설계 메모

- 관련 테이블: `abuse_report`, `match_case`, `notification`. 대상은 회원·학원·구인 가운데 하나만 채우고, 신고가 시작된 매칭은 `target_case_id`에 함께 남깁니다.
- `category`는 공고 내용 / 프로필 내용 / 기타를 구분하고 `report_type`은 "부정확한 구인 조건 안내", "프로필 수업 경력" 같은 신고 유형입니다. 신고 유형의 선택 목록 전체는 아직 정하지 않았습니다.
- 신고 번호는 연도와 그해 순번을 이어 발급합니다. 같은 해에 순번이 겹치지 않도록 발급을 한 트랜잭션 안에서 처리합니다.
- ERD 반영: `abuse_report.reported_snapshot`에 신고 당시 표시된 내용을 보존합니다. 화면이 보낸 내용을 믿지 않고 서버가 신고자가 실제로 본 회차·버전에서 가져오며, 당시 비공개였던 정보는 넣지 않습니다. 신고 뒤 상대가 내용을 고쳐도 이 사본은 바뀌지 않습니다. 첫 버전에서는 신고에 파일을 첨부하지 않습니다.
- 신고와 개인 차단은 별도 기능입니다. 운영자가 자신의 차단 목록에 신고 대상을 넣는 흐름으로 만들지 않습니다.
- 매칭 화면 밖에서 신고하는 경로(계정 화면의 "차단·신고" 탭)는 아직 디자인이 없어 다루지 않았습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant user as 신고 회원
    participant safety as 신고 처리
    participant db as PostgreSQL
    participant operator as 운영자
    user->>safety: 매칭과 신고 대상 구분 및 유형과 내용 제출
    safety->>db: 매칭 당사자 여부와 신고 대상 조회
    db-->>safety: 확인 가능한 신고 대상
    safety->>safety: 대상 구분과 필수 내용 검사
    safety->>db: 신고 번호 발급과 신고 당시 내용 사본 및 접수와 알림 기록
    db-->>safety: 접수 번호
    safety-->>user: 접수 완료
    operator->>safety: 미처리 신고 조회
    safety->>db: 운영 권한으로 신고 목록 조회
    db-->>safety: 검토할 신고
    safety-->>operator: 신고 내용 표시
```

</details>
