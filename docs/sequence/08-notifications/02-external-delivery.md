# 08-02. 외부 알림 발송과 재시도

[전체 목차](../README.md)

업무 처리 후 DB에 남긴 알림을 이메일로 보내는 흐름입니다. 첫 버전의 외부 채널은 이메일 하나입니다. 회원은 [이메일 알림 수신 설정 API](../../notification-settings-api.md)에서 전체 수신과 추천·면접 항목을 각각 선택합니다.

<!-- rendered-sequence -->
![08-02. 외부 알림 발송과 재시도](./images/02-external-delivery.svg)

[그림 크게 보기](./images/02-external-delivery.svg)

## 흐름 설명

1. 발송 작업이 `notification_delivery`(알림 발송)에서 발송 대기(`PENDING`)이고 시도할 시각이 된 건을 잠그고 가져갑니다. 가져간 건에는 처리 기한(`lease_until`)을 적어 다른 작업이 같은 건을 동시에 보내지 않게 합니다.
2. 받는 사람의 알림 설정과 이메일 주소를 확인합니다. 설정에서 꺼 둔 종류이거나 이메일 수신을 꺼 두었으면 보내지 않고 `SKIPPED`로 남깁니다. 학원 검수 결과는 선택 설정과 무관하게 활성 회원의 인증된 주소로 보냅니다. 가입·비밀번호 재설정과 [알림 주소 확인](../01-auth/04c-notification-email.md)은 별도 절차입니다. 발송·재시도 전에 요청의 유효성을 다시 확인합니다. 종료·대체된 회차의 응답 요청과 이의 접수·확정 이후의 채용 확인 요청은 `SKIPPED`로 남깁니다. 정기 작업이 늦어져도 응답 기한 또는 채용 확인 기한을 넘긴 요청은 발송하지 않습니다.
3. 이메일 발송사(AWS SES)에 전송을 요청합니다. 일시적 실패라면 횟수와 다음 재시도 시각을 저장합니다. 다시 보내기는 실제 발송에 실패했을 때만 합니다. 받는 사람이 읽지 않았다는 이유로 다시 보내지 않습니다.
4. 재시도 후 발송사 접수 결과를 기록합니다. 발송사 접수와 사용자의 실제 수신·읽음은 구분합니다.

## 동작과 검증

- [운영 설정](../../infrastructure.md)을 켠 뒤 기본 15초 간격으로 최대 20건을 확인합니다. 한 번에 한 건씩 선점하고 DB 트랜잭션을 닫은 상태에서 전송합니다. 최초 가동 기준보다 먼저 쌓인 건은 `SKIPPED`로 남깁니다.
- 추천 이메일은 한국 시각 09시 이상 21시 미만에만 보냅니다. 다음 아침이 응답 기한과 같거나 더 늦으면 건너뜁니다. 면접은 일정 회차와 현재 선택을, 채용 확인은 강사의 응답 상태와 기한을 대조합니다.
- `./gradlew test --tests '*EmailDispatchTests' --tests '*EmailSchedulerTests' --tests '*SmtpResponseTests'`로 DB 처리와 정기 실행, SMTP 접수·거절·응답 유실을 확인할 수 있습니다. 실제 SES 계정 없이 테스트용 PostgreSQL과 로컬 모의 수신 서버를 사용합니다.

## 발송 결과와 재시도

한 건을 선점할 때 시도 횟수를 1 늘리고 처리 기한을 60초 뒤로 정합니다. 발송 결과는 같은 시도 번호와 처리 기한을 가진 작업만 기한 안에 기록합니다. 여러 서버가 같은 대기 건을 읽어도 실제 선점은 한 작업만 할 수 있습니다.

| 확인한 결과 | 상태 | 최근 오류 코드 | 다음 처리 |
| --- | --- | --- | --- |
| SMTP 접수 성공 | `SENT` | 없음 | 접수 시각을 기록하고 종료합니다. 읽음 여부는 별도로 관리합니다. |
| 연결 실패 또는 명시적인 일시 거부(4xx) | `PENDING` | `SMTP_TEMPORARY` | 실패 시각부터 1분, 5분, 30분 간격으로 최대 세 번 더 시도합니다. |
| 마지막 시도에서도 일시 거부 | `FAILED` | `RETRY_EXHAUSTED` | 자동 재시도를 끝냅니다. |
| 잘못된 주소, 인증 실패, 명시적인 영구 거부(5xx) | `FAILED` | `SMTP_REJECTED` | 수신 주소나 발송 설정을 확인합니다. |
| 응답 유실 또는 처리 기한 만료 | `FAILED` | `ACCEPTANCE_UNKNOWN` | 중복 가능성이 있으므로 자동 재전송하지 않습니다. |
| 수신 자격 상실, 요청 무효·기한 경과, 가동 전 기록 | `SKIPPED` | 없음 | 재시도하지 않습니다. |

기본값은 최초 발송을 포함해 최대 4회입니다. `BATON_NOTIFICATION_EMAIL_RETRY_DELAYS`에 ISO 8601 간격을 쉼표로 구분해 설정할 수 있습니다. 기본값은 `PT1M,PT5M,PT30M`입니다. 야간 등으로 예약만 미루면 시도 횟수가 증가하지 않습니다.

발송사가 이미 접수한 뒤 서버가 멈추면 DB에 성공 기록이 없을 수 있습니다. 선점 직후 전송 전에 멈춘 경우와 구별할 수 없어 둘 다 접수 불명으로 처리합니다. 실제로 전송되지 않은 건도 자동 재발송이 보류될 수 있습니다. 이미 전송 중인 건은 사용자가 응답해도 접수 결과를 기록하며, 응답 뒤 무효가 된 요청은 다시 보내지 않습니다.

상단 그림은 일시적 실패 뒤 접수에 성공하는 예시입니다. 현재 SMTP 경로는 발송 식별자를 따로 저장하지 않습니다. 재시도와 동시 처리 검증에는 `./gradlew test --tests '*EmailRetryTests' --tests '*EmailRetryPolicyTests' --tests '*FailedEmailApiTests'`를 씁니다.

## 운영자의 수동 재발송

```mermaid
sequenceDiagram
    actor admin as 운영자
    participant api as 알림 API
    participant db as PostgreSQL
    participant worker as 발송 작업
    admin->>api: 최종 실패 목록 조회
    api-->>admin: 발송 ID, 종류, 실패 코드, 누적 횟수, 실패 시각
    admin->>api: 한도 소진 건 재예약 (발송 ID와 조회한 횟수)
    api->>db: 같은 발송 행 잠금
    alt 동일한 수동 예약이 이미 대기 중
        api-->>admin: 202 기존 예약 유지
    else 자격 상실, 기한 경과, 접수 불명 또는 재시도 불가
        api-->>admin: 409 상태 충돌
    else 현재도 발송 가능
        api->>db: 다음 시각과 감사 기록을 함께 저장
        api-->>admin: 202 예약 접수
        worker->>db: 예약 시각에 자격을 다시 검사하고 선점
    end
```

[운영자 API](../../notification-email-admin-api.md)는 자동 재시도 한도를 소진한 이메일에만 추가 시도 한 번을 예약합니다. 이후 전송은 상단 그림과 같은 작업이 맡습니다. 수동 시도에서 일시 실패하면 자동 재시도를 새로 시작하지 않습니다.

## 설계 메모

- 관련 테이블: `notification`, `notification_delivery`, `account`(`email`, `notify_new_match`, `notify_interview_change`, `notify_email`). 업무 변경과 알림 생성은 같은 DB 트랜잭션, 외부 전송은 커밋 이후입니다. 발송 실패 때문에 이미 저장된 추천·응답·결제를 되돌리지 않습니다.
- 확정(2026-12-16): 알림(`notification`)은 서비스 안 알림과 읽음 상태를 맡고, 외부 발송 상태는 `notification_delivery`에 채널별로 둡니다. 알림을 만들 때 보낼 채널마다 발송 한 줄을 같은 트랜잭션에서 만듭니다. 지금 채널은 이메일(`EMAIL`) 하나이고, 앱을 만들 때 앱 푸시(`PUSH`)를 더합니다. 같은 알림을 같은 채널로 두 번 만들지 않습니다(`notification_id`, `channel` 고유).
- 알림함에 쌓이는 서비스 안 알림은 설정과 관계없이 만듭니다. 설정은 이메일을 보낼지에만 적용합니다.
- 면접 취소, 조건 변경 안내, 면접 장소 변경은 "면접 일정 변경" 설정(`notify_interview_change`)을, 조건 변경 뒤 다시 응답 요청은 "새 추천 도착" 설정(`notify_new_match`)을 따릅니다.
- 발송 작업은 같은 Spring Boot 프로그램의 백그라운드 작업으로 표현했습니다. 별도 MSA·메시지 브로커 도입을 확정한 것이 아닙니다.
- `(event_key, recipient_id)`는 알림 생성 중복을 막지만 외부 전송의 정확히 한 번 전달까지 보장하지 않습니다. SMTP 접수와 DB 기록을 한 트랜잭션으로 묶을 수 없기 때문입니다.
- 이메일 본문에는 상대의 이름·연락처 같은 비공개 정보를 넣지 않습니다. 면접 장소 변경 알림에도 주소를 넣지 않습니다. 첫 버전에는 문자 발송이 없습니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant worker as 발송 작업
    participant db as PostgreSQL
    participant sender as 이메일 발송사
    worker->>db: 발송할 알림의 처리권 확보
    db-->>worker: 알림과 수신자의 알림 설정 및 이메일 주소
    worker->>worker: 알림 설정·대상 회차·요청 유효성 확인
    alt 수신 거부 또는 이미 끝난 요청
        worker->>db: 보내지 않음으로 기록
    else 보낼 알림
        worker->>sender: 이메일 전송 요청
        sender-->>worker: 일시적 전송 실패
        worker->>db: 실패 횟수와 재시도 시각 저장
        db-->>worker: 다음 발송 대기
        worker->>db: 재시도 시각 도래 후 처리권 확보
        db-->>worker: 재시도할 알림
        alt 여전히 유효한 알림
            worker->>sender: 같은 알림 재전송
            sender-->>worker: 접수 결과와 발송 식별자
            worker->>db: 발송 접수 상태 기록
        else 처리 중 종료된 요청
            worker->>db: 보내지 않음으로 기록
        end
    end
```

</details>
