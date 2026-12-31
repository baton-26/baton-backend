# 강사의 채용 확인과 운영자의 이의 처리

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)

[채용 기록](09-hiring-result.md)을 강사가 확인합니다. 이의가 접수되면 양측의 정보 공개를 즉시 중단하고 운영자가 사실을 확인해 결론을 냅니다.

**API** · [채용 확인과 이의 처리](../../interview-api.md#채용-확인과-이의-처리)에서 이의 목록 조회와 최종 결정을 분리합니다. 확인 기한 정각부터는 원래 기한으로 확정하고 뒤늦은 이의는 `409`로 거절합니다.

<!-- rendered-sequence -->
![채용 확인, 이의 접수 및 운영자 최종 결정](./images/09b-hiring-confirm.svg)

[그림 크게 보기](./images/09b-hiring-confirm.svg)

1. 원장 또는 대리 운영자가 채용을 기록하면 `hiring_outcome = HIRED`로 두고 확인 기한(기본 2일)을 정합니다. 강사에게 “기한까지 답이 없으면 채용으로 확정돼요”라고 안내합니다. 기한은 서버 설정값입니다.
2. 기한 전에 강사가 “맞아요”를 누르면 확인 시각을 기록하고 채용으로 매칭을 닫습니다. 응답 가능한 강사가 이의 없이 기한에 도달한 경우에도 채용으로 확정합니다. 유효한 공개 동의는 확인 시각 또는 무응답 기한부터 최대 7일 유지합니다.
3. 기한 전에 강사가 “아니에요”를 누르면 같은 트랜잭션에서 `hiring_disputed_at`을 기록하고 `UNDER_REVIEW`로 전환합니다. 양쪽의 유효한 동의를 즉시 종료하고(`HIRING_DISPUTED`) 원장 알림과 이력을 남깁니다. 강사에게 접수 결과를 보여 줍니다. 양측은 상대 정보를 볼 수 없으며 매칭은 확인이 끝날 때까지 `INTERVIEWING`으로 유지합니다.
4. 운영자 확인 목록은 `UNDER_REVIEW`이며 최종 결정 전인 건을 조회합니다. 강사가 정지·탈퇴로 응답할 수 없는 건도 포함하며, 이 경우 이의 시각은 비어 있습니다. 목록을 열어도 처리 완료로 간주하지 않습니다. 권한 있는 운영자가 원장과 강사에게 각각 직접 확인합니다. 확인하는 동안 DB 잠금을 잡아 두지 않습니다.
5. 운영자가 근거와 최종 결과를 제출하면 권한과 미처리 상태를 재검사합니다. 채용(`HIRED`) 또는 미채용(`NOT_HIRED`)으로 매칭을 닫고 `hiring_dispute_reviewed_at`을 기록합니다. 채용일 때만 `hiring_confirmed_at`을 채웁니다. `progress_event`에는 사건 종류 `HIRING_DISPUTE_RESOLVED`, 열람 범위 `OPERATOR_ONLY`로 담당자·시각·근거·결과를 남기고 양측에는 결과만 알립니다. 이 작업을 함께 커밋합니다.

**관련 테이블** · [매칭과 채용 기록](../../erd.md#match_case-매칭), `disclosure_consent`, `progress_event`, `audit_event`, `notification`, `notification_delivery`.

**기한과 중복 처리** · 강사 응답, 정기 작업, 운영자 결정은 모두 `match_case`를 잠근 뒤 현재 상태를 다시 읽습니다. 자동 확정은 확인 기한이 있고 기한에 도달한 `HIRED` 중 아직 확정·이의·종료되지 않은 건에만 적용합니다. 작업이 늦어져도 조회와 응답은 같은 기준으로 판단합니다. 중복 요청은 이력·알림을 다시 만들지 않으며 상충하는 결정은 거절합니다.

**비공개 원칙** · 근거는 운영자만 읽습니다. 담당자 이름·연락처 등 개인정보를 알림에 쓰지 않습니다. 운영자가 채용으로 확정해도 종료된 동의와 모집은 되살리지 않습니다. 원장이 처음부터 미채용을 기록한 경우에는 강사 확인을 요청하지 않습니다. 최종 결정 뒤 정정 기준은 미정입니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor teacher as 강사
    participant service as 매칭 서비스
    participant db as PostgreSQL
    actor admin as 운영자
    participant task as 기한 확인 작업
    service-->>teacher: 채용 확인 요청 및 무응답 시 확정 기한 안내
    opt 강사가 응답한 경우
        teacher->>service: 내 채용 기록에 대한 응답
        service->>db: 매칭 잠금 후 당사자·확인 기한·현재 상태 조회
        alt 확인 대기 중이고 기한 내 동의
            service->>db: 채용 확정 시각과 매칭 종료 저장
            service-->>teacher: 채용 확정
        else 확인 대기 중이고 기한 내 이의
            service->>db: 이의 접수와 운영자 확인 중 전환
            service->>db: 양측 동의 종료·이력·원장 알림 함께 커밋
            service-->>teacher: 이의 접수와 정보 비공개 안내
            admin->>service: 미처리 이의 목록 조회
            service-->>admin: 권한 확인 후 검토 대상 반환
            admin->>admin: 원장과 강사 양쪽에 직접 사실 확인
            admin->>service: 채용 또는 미채용 및 근거 제출
            service->>db: 매칭 잠금 후 미처리 여부 재검사
            opt 권한이 있고 확인 중인 건
                service->>db: 매칭 종료·최종 결과·담당자 이력·양측 알림 저장
            end
            service-->>admin: 처리 결과 안내
        else 기한 경과 또는 처리한 요청
            service-->>teacher: 현재 결과 안내
        end
    end
    task->>service: 기한에 도달한 채용 대기 건 확인
    service->>db: 잠금 후 이의·확정·종료 여부 재검사
    opt 미응답이며 이의가 없는 확인 대기 건
        service->>db: 채용 확정 및 매칭 종료
    end
```

</details>

## 강사가 응답할 수 없을 때

강사 계정 이용 제한 시 기존 확인 대기 건을 `UNDER_REVIEW`로 바꿉니다. 이미 이용이 제한된 강사에게 새로 채용을 보고한 경우도 같습니다. 자동 확정 전에 자격을 재검사하며, 검토 대기 건은 계정 이용이 재개돼도 자동 확정하지 않습니다. 강사의 이의 제기 시각은 비워 두고 운영자 목록과 최종 결정 절차를 공유합니다.
