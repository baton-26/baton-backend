# 학원이 면접 후보 시간 제시하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

양측 면접 의사가 확인된 뒤 학원이 후보 시간 3개와 면접 장소를 정해 보냅니다. 그림은 하나의 백엔드 안에서 처리하는 구현 전 흐름입니다.

<!-- rendered-sequence -->
![학원이 면접 후보 시간 제시하기](./images/01-slots-propose.svg)

[그림 크게 보기](./images/01-slots-propose.svg)

1. 원장은 해당 매칭의 당사자여야 하며, 양측이 면접 의사를 확인한 상태에서 후보를 제시합니다. 활성 계정·학원 검수·차단·제재 등 진행 자격도 확인합니다.
2. 후보의 시작·종료 순서, 지난 시간 여부와 중복을 검사합니다. 면접 장소는 공고를 등록한 학원의 주소가 기본값이며, 원장이 카페나 화상 면접처럼 다른 장소로 바꿀 수 있습니다(`interview.venue`. 비우면 학원 주소). 최초 제시는 현재 일정 회차에 저장하고, 이미 보낸 후보를 바꾸는 경우에는 별도 재조율 흐름을 사용합니다.
3. 면접(`interview`) 줄은 양쪽이 모두 면접을 희망했을 때 이미 만들어져 있습니다. 여기에 면접 장소를 적고 후보 시간, 진행 이력·알림 기록을 한 트랜잭션에 저장합니다. 후보의 `case_id`와 `schedule_version`을 같은 면접·회차로 맞춥니다.
4. 커밋 후 알림을 별도로 전달합니다. 강사에게 시간과 익명 조건을 보여주되 학원명·담당자 연락처·면접 장소는 공개하지 않습니다. 강사 화면에는 "정확한 위치는 양측이 공개에 동의한 후 알려드려요."만 보여 주고 장소의 종류(학원인지 아닌지)도 알리지 않습니다.

**관련 테이블:** `match_case`, `interview`, `interview_slot`, `progress_event`, `notification` 및 회원·학원·차단·제재 관련 테이블.

**미정·제안:** 화면과 사업 흐름은 후보 3개를 기준으로 합니다. 최소·최대 개수나 후보 유효 기간은 구현 전에 확정해야 합니다. 면접 횟수 한도(5회)와 이용 차감은 유료 단계의 내용이며 첫 버전(무료 운영)에는 적용하지 않습니다. 장소는 원장만 정하며 면접 시간 전까지 바꿀 수 있습니다.

다음: [강사가 후보 시간 선택](02-slot-select.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor owner as 원장
    participant service as 면접 서비스
    participant database as PostgreSQL
    owner->>service: 면접 후보 시간 3개와 면접 장소 제출
    service->>database: 매칭과 현재 면접 및 이용 자격 조회
    database-->>service: 양측 면접 의사와 현재 회차
    service->>service: 당사자 권한과 시간 범위 및 중복 검사
    alt 새 후보를 제시할 수 있음
        service->>database: 면접·장소와 후보 및 이력과 알림 저장
        database-->>service: 트랜잭션 완료
        service-->>owner: 강사 선택 대기 안내
    else 입력 또는 진행 상태가 올바르지 않음
        service-->>owner: 수정할 항목 안내
    end
```

</details>
