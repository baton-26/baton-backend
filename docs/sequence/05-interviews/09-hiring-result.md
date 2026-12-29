# 채용 결과 기록하기

[전체 목차](../README.md) · [현재 ERD · v3](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)

면접을 진행한 매칭의 채용 여부를 원장이 기록합니다. 면접 진행 여부와 채용 결과는 별개이며, 한 강사를 채용하지 않았다고 구인 전체를 미채용으로 보지 않습니다.

**API** · [채용 결과](../../interview-api.md#채용-결과)에서 원장은 모집 종료를 직접 선택하며 운영자 대리 보고는 모집을 유지합니다. 결정 전으로 기록한 지 3일 뒤에도 미결이면 원장에게 한 번만 알립니다. 보류 결과를 바꿀 때는 사유가 필요합니다.

**원장이 채용을 선택하면 제출 전에 확인할 내용**

1. 원장 본인의 채용 결과 목록·상세에서 `jobRequestId`를 읽어 [해당 공고](../../job-api.md#채용-보고와-함께-모집-종료)를 조회합니다. 채용 결과의 `id`는 매칭을 가리킵니다.
2. 모집 중이거나 중지된 공고만 “이 공고의 모집을 종료할까요?”라고 묻습니다. 종료를 고르면 `closeJob: true`와 함께 공고의 `rowVersion`을 `jobVersion`으로 보냅니다. 모집을 유지하거나 이미 종료된 공고라면 `closeJob: false`만 채용 결과에 덧붙입니다.
3. 보고할 때는 매칭 ID를 사용합니다. 서버가 해당 매칭의 공고를 찾아 처리합니다. 공고 버전이 바뀌어 `409 STATE_CONFLICT`가 발생하면 두 변경 모두 저장되지 않습니다. 결과와 공고를 다시 읽고 선택을 확인합니다.

**결과를 제출한 뒤의 처리**

<!-- rendered-sequence -->
![채용 결과 기록하기](./images/09-hiring-result.svg)

[그림 크게 보기](./images/09-hiring-result.svg)

1. 결과는 그 공고가 속한 학원의 원장이 기록하고, 권한 있는 운영자가 대신 기록할 수 있습니다. 강사는 결과를 조회하며, 채용 기록에 대해서만 [맞는지 답합니다](09b-hiring-confirm.md).
2. [면접을 진행했다고 기록](08-interview-held-record.md)한 매칭에서만 채용 / 미채용 / 아직 결정 전 가운데 하나를 받고, 현재 결과와 기록자·기록 시각을 저장합니다. ‘운영자 확인 중’은 이의 접수로만 진입합니다. 확인 중인 건이나 최종 확정된 건은 일반 결과 입력으로 덮어쓸 수 없습니다.
3. 원장이 모집 종료를 선택한 경우에만 채용 기록과 함께 공고를 종료합니다. 강사 확인 기한(기본 2일)을 저장하고 강사에게 기한과 무응답 시 확정된다는 안내를 담은 알림(`HIRING_CONFIRM_REQUEST`)을 보냅니다. 유효한 동의만 유지합니다. 확인 대기 중에는 매칭을 열어 두고 최종 결과가 정해질 때 닫습니다.
4. 미채용이면 매칭을 그 사유로 닫고 강사에게 결과를 알립니다. 공개 동의를 종료해(`MATCH_CLOSED`) 양쪽 모두 상대 정보를 더 볼 수 없습니다. 채용·미채용으로 끝난 조합은 다시 추천하지 않습니다.
5. 아직 결정 전이면 매칭을 열어 둔 채 강사에게는 "면접이 완료되었어요. 채용 결과를 기다리고 있어요"를 보여 주고, 서버 설정 기간이 지나면 원장에게 "채용 결과를 기록해 주세요" 알림을 보냅니다.
6. 보류 중인 결과를 변경할 때는 변경 전후 값·사유·처리자를 진행 이력에 남깁니다. 같은 채용 보고를 재전송해도 확인 기한을 연장하거나 알림을 중복 생성하지 않습니다. 현재 결과·이력·알림 기록을 한 트랜잭션으로 저장하고 외부 전송은 나중에 처리합니다.

**관련 테이블** · `match_case.job_request_id`, `match_case.hiring_outcome`, `result_reported_by`, `result_reported_at`, `hiring_confirm_due_at`, `state`, `close_reason`, `closed_at`, `interview.held_status`, `disclosure_consent`, `progress_event`, `notification`, `job_request.row_version`, `job_event`.

**확정(2026-12-17):** 채용을 기록해도 공고를 자동으로 종료하지 않고 원장에게 묻습니다. 묻는 시점은 강사의 확인을 기다린 뒤가 아니라 채용을 기록할 때입니다. 원장 본인이 채용했다고 기록한 것이므로 원장의 책임으로 봅니다. 모집 종료는 최종이라, 나중에 이의가 접수되거나 미채용으로 확정돼도 이미 종료한 공고는 다시 열리지 않습니다.

**미정·보완** · 여러 명 중 일부를 채용했을 때의 처리와 최종 확정 뒤 정정 가능 여부·기한은 미정입니다. 기한은 화면에 고정하지 않습니다. 유료 전환 시 적립금은 구인 전체의 최종 결과와 면접 인정 횟수를 확정한 뒤 정산합니다.

다음: [채용 기록을 강사가 확인하기](09b-hiring-confirm.md)

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    actor reporter as 원장 또는 운영자
    participant service as 매칭 서비스
    participant database as PostgreSQL
    reporter->>service: 채용 결과 제출(채용이면 모집 종료 여부도 함께)
    service->>database: 모집도 종료하면 공고 먼저, 이후 매칭 잠금과 진행 기록 조회
    database-->>service: 현재 결과와 진행 기록
    service->>service: 권한·면접 진행·이의 처리 및 확정 여부 검사
    alt 채용
        service->>database: 채용 기록과 강사 확인 기한 및 이력과 확인 요청 알림 저장
        service->>database: 모집 종료를 골랐으면 공고 종료와 모집 이력 저장
        database-->>service: 트랜잭션 완료
        service-->>reporter: 채용 기록 완료와 강사 확인 대기 안내
    else 미채용
        service->>database: 결과·매칭 종료·동의 종료와 이력·알림 저장
        database-->>service: 트랜잭션 완료
        service-->>reporter: 결과 기록과 매칭 종료 완료
    else 아직 결정 전
        service->>database: 결과 대기와 기록자 및 이력과 강사 안내 저장
        database-->>service: 트랜잭션 완료
        service-->>reporter: 나중에 결과 기록 안내
    else 권한 없음·미진행·이의 처리 중·이미 확정
        service-->>reporter: 기록할 수 없는 이유 안내
    end
```

</details>
