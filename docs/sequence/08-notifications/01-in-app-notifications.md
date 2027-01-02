# 08-01. 알림함 조회와 읽음 처리

[전체 목차](../README.md)

회원이 자신의 알림을 확인하고 읽음 상태로 바꾸는 흐름입니다.

[운영 안내](../../operator-api.md#회원-안내-조회)는 공고·매칭의 식별자만 전달합니다. 회원이 안내를 열 때마다 현재 열람 권한과 작성 당시 수신자를 확인합니다. 안내 본문과 내부 메모는 알림함에 표시하지 않습니다.

<!-- rendered-sequence -->
![08-01. 알림함 조회와 읽음 처리](./images/01-in-app-notifications.svg)

[그림 크게 보기](./images/01-in-app-notifications.svg)

## 흐름 설명

1. 서버가 로그인한 회원의 알림만 조회합니다.
2. 회원이 알림을 누르면 수신자 권한을 다시 확인합니다.
3. 읽음 시각을 기록하고 관련 화면으로 이동합니다.
4. 이동한 화면에서도 현재 권한을 확인합니다.

## 설계 메모

- [개인정보 정리 실패](../../notification-api.md#운영자-홈의-개인정보-정리-실패-알림)는 운영자 본인이 받은 알림만 `scope=PRIVACY_CLEANUP`으로 조회·집계합니다. 한 건을 확인하면 최초 읽음 시각을 남기고 화면 이동 없이 목록과 건수를 갱신합니다. 다른 운영자의 읽음 상태와 정리 실행 결과는 바뀌지 않습니다.
- 관련 테이블: `notification`. 이메일 같은 외부 채널로 보낸 상태는 `notification_delivery`에 따로 둡니다([외부 알림 발송](02-external-delivery.md)). 전체 읽음도 현재 회원의 알림에만 적용합니다.
- 과거 알림을 받았다는 이유로 만료·종료·차단된 개인정보를 다시 열람할 수는 없습니다.
- 자기가 한 일은 본인에게 알리지 않습니다. 상대가 한 일과 서버가 자동으로 처리한 일을 알립니다. 예를 들어 자기가 바꾼 조건이나 면접 장소에 대한 알림은 본인에게 보내지 않고, 모집 마감이 지나 서버가 모집을 중지한 일은 원장에게 알립니다.
- 알림 제목과 내용에는 익명 번호(TC-, AC-)만 쓰고 상대의 이름·학원명·연락처·주소를 넣지 않습니다. 면접 장소 변경 알림도 주소 없이 보내고 화면에 들어가서 확인하게 합니다.
- 추가한 알림 종류와 이동 화면: `RECONFIRM_REQUEST`(조건 변경 뒤 다시 응답 요청 → 추천 상세), `CONDITION_CHANGE_NOTICE`(조건 변경 안내. 면접은 그대로 진행 → 면접 화면), `INTERVIEW_PLACE_CHANGED`(면접 장소 변경. 강사에게만 → 정보 공개 화면), `INTERVIEW_CANCELLED`(면접 취소 → 취소 안내 화면). 2026-12-17에 추가: `HIRING_CONFIRM_REQUEST`(채용 기록 확인 요청. 강사에게만 → [채용 확인 화면](../05-interviews/09b-hiring-confirm.md)), `JOB_AUTO_PAUSED`(모집 마감이 지나 모집 중지됨. 원장에게만 → 공고 관리 화면).
- [기한 안내](../04-matching/03-response-expiry.md)는 응답 기간이 처음부터 24시간 이하이면 생략합니다. 그 외에는 기한 하루 전부터 아직 응답하지 않은 사람에게만 회차당 한 번 기록합니다. 알림을 눌러도 [현재 회차의 응답 규칙](../04-matching/02-recommendation-response.md)을 다시 확인합니다. 기한 전이고 상대가 아직 답하지 않았을 때만 희망을 거절로 바꿀 수 있습니다.
- 한쪽이 거절하면 상대에게 즉시, 무응답이면 기한에 양측에 같은 종료 문구를 알립니다. 학원 제외를 일반 거절과 구분해 보여 주지 않습니다.
- 채용 보고 알림은 [결과 상세](../../interview-api.md#채용-결과)의 현재 확인 기한과 무응답 안내를 함께 표시합니다. 강사가 직접 확인하면 원장에게, 무응답으로 확정하면 양측에 `HIRING_CONFIRMED`를 알립니다.
- 강사가 채용에 이의를 제기하면 원장에게 접수 사실(`HIRING_DISPUTED`)을 알립니다. 운영자가 결정하면 양측에 최종 결과(`HIRING_DISPUTE_RESOLVED`)를 알립니다. 운영자 메모·근거와 개인정보는 표시하지 않습니다. 과거 회차의 알림을 눌러도 현재 상태와 권한을 다시 확인합니다.
- `event_key`는 알림을 만든 사건의 ID와 알림 종류를 합쳐 만듭니다(사건 ID 예: `match_round.id`, `progress_event.id`, `verification_case.id`, `abuse_report.id`).
- 공고로 이동하는 알림은 `notification.job_request_id`로 연결합니다. 결제·적립금으로 이동하는 알림의 연결은 유료 단계에서 보완합니다.

<details>
<summary>Mermaid 원본 보기</summary>

```mermaid
sequenceDiagram
    autonumber
    participant user as 회원
    participant notification as 알림 처리
    participant db as PostgreSQL
    user->>notification: 알림함 열기
    notification->>db: 현재 회원의 알림 조회
    db-->>notification: 알림과 읽음 상태
    notification-->>user: 알림 목록 표시
    user->>notification: 알림 선택
    notification->>db: 수신자 검사 후 읽음 기록
    db-->>notification: 읽음 처리 결과
    notification-->>user: 관련 화면으로 이동
```

</details>
