# 조건 변경 뒤 상대에게 다시 묻기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

응답 기간 중 중요 조건이 바뀌면 현재 열려 있는 추천을 다시 대조합니다. 이미 끝난 조합은 재추천 규칙을 따릅니다.

<!-- rendered-sequence -->
![조건 변경 뒤 상대에게 다시 묻기](./images/04-condition-reconfirm.svg)

[그림 크게 보기](./images/04-condition-reconfirm.svg)

1. [구인 조건 수정](../03-jobs/02-job-conditions-update.md)이나 [강사 프로필 저장](../02-profiles/04-instructor-profile.md)이 중요 조건을 바꿨을 때, 그 조건 저장과 같은 트랜잭션에서 실행합니다. 중요 조건은 추천 결과를 바꿀 수 있는 모든 입력: 과목, 수강 대상, 지역, 요일·시간, 기간·시작일, 수업 형태, 급여, 경력, 수업 외 업무, 조건별 필수/협의입니다. 안내 문구만 고친 경우에는 회차와 기한을 그대로 둡니다.
2. `match_case`를 ID 순서로 잠근 뒤 최신 회차가 열려 있는지 확인합니다. 종료·대체된 회차는 건너뛰고, 기한이 지났으면 [만료 처리](03-response-expiry.md)합니다. 제외·차단·제재·탈퇴 등으로 진행할 수 없으면 새 회차를 만들지 않습니다. 구직·모집 중지만으로 진행 중인 건을 취소하지 않습니다. 새 조건이 맞으면 기존 회차를 `REPLACED`로 닫고 `RECONFIRM` 회차를 만듭니다. 바꾼 쪽의 기존 `WANT`만 유지하며, 미응답을 희망으로 간주하지 않습니다.
3. 새 응답 기한은 조건을 바꾼 시각부터 서버 설정 기간(`baton.matching.reconfirmation-period`, 기본 48시간)이며 양쪽에 똑같이 적용합니다. 공고의 모집 마감 시각을 넘지 않습니다. 상대에게는 변경 전·후 값과 새 기한을 알립니다.
4. 새 조건으로는 더 이상 맞지 않으면(양쪽 필수 조건이 충돌하는 경우 등) 회차를 `CONDITION_ENDED`로 닫고 매칭을 종료합니다. 양쪽에는 "공고 조건이 변경되어 종료되었습니다"처럼 조건 변경에 따른 종료임을 알립니다. 거절이 아니므로 재추천 대기 기간을 적용하지 않습니다.

**관련 테이블:** `match_round`(`kind`, `changed_side`, `snapshot`, `outcome`), `match_case`, `job_event`(`CONDITION_CHANGED`, `changes`), `job_request.condition_changed_at`, `instructor_profile.condition_changed_at`, `progress_event`, `notification`.

**구현 기준** · 이전·새 회차의 익명 조건 사본으로 변경점을 보여 줍니다. [확인값](../../condition-api.md)을 대조한 뒤 조건 저장·회차 대체·알림과 이메일 발송 대기 생성을 함께 커밋합니다. 실제 발송은 별도 작업입니다. 과거 회차 ID로 온 새 응답은 `409`로 거절하고 최신 상태를 안내합니다. 거절·무응답으로 끝난 조합은 다시 묻기 대상에서 빼고 [재추천 자격](01-recommendation-create.md)을 새로 판단합니다. 면접 단계에는 [면접 단계의 조건 변경](05-continue-check.md)을 적용합니다. 반복 변경 알림을 묶을지는 미정입니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant profile as 조건 저장 처리
    participant service as 매칭 서비스
    participant database as PostgreSQL
    profile->>service: 조건 저장과 같은 트랜잭션에서 중요 조건 변경과 바꾼 쪽 전달
    service->>database: 매칭을 ID 순서로 잠그고 최신 회차·기한 조회
    database-->>service: 대상 매칭과 양쪽 현재 조건
    loop 매칭 한 건씩
        service->>service: 새 조건으로 추천 가능 여부 다시 대조
        alt 종료·대체·기한 도달 또는 제외·차단 등 제한
            service->>service: 새 회차 생성을 막고 기한 도달 시 만료 처리
        else 진행 가능하고 조건 일치
            service->>database: 기존 회차 대체와 새 회차 저장
            service->>database: 상대에게 변경 전후와 새 기한 알림 저장
        else 더 이상 맞지 않음
            service->>database: 회차와 매칭 종료 및 양쪽 종료 알림 저장
        end
    end
    service-->>profile: 반영한 매칭 수
    profile->>database: 조건 저장과 함께 커밋
```

</details>
