# 학원이 면접 일정 최종 확인하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

강사가 선택한 같은 시간을 원장이 최종 확인해 면접 일정을 확정합니다. 일정 확정만으로 개인정보를 공개하지 않습니다.

<!-- rendered-sequence -->
![학원이 면접 일정 최종 확인하기](./images/03-schedule-confirm.svg)

[그림 크게 보기](./images/03-schedule-confirm.svg)

[확정 API](../../interview-api.md)에서 선택한 시간이 이미 시작됐으면 확정을 거절합니다. 성공한 동일 요청을 다시 보내도 확정 시각과 알림은 바뀌지 않습니다. 무료 운영 중에는 이용 횟수를 차감하지 않습니다.

1. 원장이 화면에서 본 후보 ID와 회차를 보내면 서비스는 현재 선택과 강사의 확인 기록을 다시 읽습니다.
2. 같은 회차·같은 후보인지, 원장이 고정된 매칭 당사자인지, 계정·검수·차단·제재 등 진행 조건이 유효한지 검사합니다. 일정 변경과 확정이 경합하면 둘 다 성공한 것처럼 처리하지 않습니다.
3. 원장 확인 시각과 현재 확정 상태를 기록하고, 최초 확정 시각은 첫 확정 때만 설정합니다. 진행 이력·알림 기록도 같은 트랜잭션에 저장합니다.
4. 양측에게 별도의 정보 공개 동의를 안내합니다. 알림에는 동의 전 개인정보가 들어가지 않으며 외부 전송은 커밋 이후 처리합니다.

**관련 테이블:** `interview.owner_confirmed_at`, `instructor_confirmed_at`, `first_confirmed_at`, `state`, `schedule_version`, `interview_slot`, `progress_event`, `notification`.

**미정·제안:** 면접 횟수 한도(5회)와 이용 차감은 유료 단계의 내용이며 첫 버전(무료 운영)에는 적용하지 않습니다. 유료로 바꿀 때에는 실제 면접 진행이 확인된 시점에만 이용 1회를 인정한다는 결정과 예약 관리를 구분해 다시 설계합니다.

다음: [양측 정보 공개 동의](05-disclosure-consent.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor owner as 원장
    participant service as 면접 서비스
    participant database as PostgreSQL
    owner->>service: 선택 후보와 현재 회차 최종 확인
    service->>database: 면접 잠금과 양측 확인 및 이용 자격 조회
    database-->>service: 현재 선택 후보와 강사 확인
    service->>service: 같은 일정 확인과 진행 가능 여부 검사
    alt 확정 가능
        service->>database: 원장 확인과 일정 확정 및 이력과 알림 저장
        database-->>service: 트랜잭션 완료
        service-->>owner: 일정 확정 및 별도 공개 동의 안내
    else 일정 변경 또는 진행 불가
        service-->>owner: 최신 일정과 상태 확인 안내
    end
```

</details>
