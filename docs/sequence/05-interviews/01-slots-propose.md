# 학원이 면접 후보 시간 제시하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)

양측 면접 의사가 확인된 뒤 학원이 후보 시간 3개와 면접 장소를 정해 보냅니다. [면접 조회와 후보 제시 API](../../interview-api.md)에서 요청과 응답 예시를 볼 수 있습니다.

<!-- rendered-sequence -->
![학원이 면접 후보 시간 제시하기](./images/01-slots-propose.svg)

[그림 크게 보기](./images/01-slots-propose.svg)

1. 양측이 희망하면 이미 생성된 면접을 각자의 목록과 상세에서 확인합니다. 승인된 학원의 원장에게만 지정 장소 또는 공고를 등록한 학원의 주소를 보여 줍니다. 재검수 중에도 기존 추천에 응답할 수 있습니다. 이때 양측은 익명 일정만 확인하고 새 후보 제시·선택·확정은 재승인까지 기다립니다.
2. 원장이 현재 일정 회차와 미래 후보 3개를 제출합니다. 장소를 생략하면 학원 주소를 사용합니다. 강사 프로필과 매칭을 순서대로 잠그고 당사자, 양측 희망, 학원 승인, 이용 상태, 차단·제재·제외와 현재 회차를 다시 확인합니다.
3. 시작과 종료는 정각 또는 30분이며 길이는 최소 30분입니다. 중복과 겹침은 거절합니다. 직전 후보가 끝나는 시각에 다음 후보가 시작할 수 있습니다.
4. 현재 회차에 장소·후보·진행 이력·강사 선택 요청 알림을 함께 저장합니다. 같은 제출을 반복하면 기존 후보 ID를 돌려줍니다. 강사에게는 시간과 익명 조건만 보입니다. 이름·연락처·장소·주소·장소 유형은 공개하지 않습니다.

### 후보가 만료되면

- 각 후보는 시작 시각부터 선택할 수 없습니다. 조회할 때 직접 판정하므로 정기 점검을 기다릴 필요가 없습니다.
- 조율 중 모든 후보가 만료되면 원장에게 새 후보 등록을 한 번 요청합니다. 점검 도중 확정·취소됐거나 이미 새 후보를 제시한 경우에는 지난 회차를 건너뜁니다.
- 원장이 현재 회차 번호로 새 후보 3개를 제출하면 이전 후보를 보존하면서 회차를 올립니다. 이전 회차 번호로 뒤늦게 온 요청은 거절합니다.

**관련 테이블**은 `match_case`, `match_round`, `interview`, `interview_slot`, `progress_event`, `notification`입니다. 이 단계에서는 서비스 안에 알림을 저장합니다. 외부 발송·진행 중 후보 변경 및 유료 면접 횟수 차감은 포함하지 않습니다.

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
