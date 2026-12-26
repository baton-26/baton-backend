# 학원과 검수 API

공통 경로는 `/api/v1`이다. 웹은 로그인 쿠키와 변경 요청의 CSRF 헤더를 보내고, 앱은 Bearer를 보낸다. [공통 오류와 목록 규칙](convention/api-convention.md)을 따른다. 원장이 다른 원장의 학원 번호를 보내면 404로 처리한다. 역할이 다르면 403, 이전 버전을 사용하면 409다.

## 원장

| 요청 | 동작 |
|---|---|
| `POST /academies` | 입력 항목만 담아 초안을 생성한다. 빈 객체도 가능하다. |
| `GET /academies` | 본인이 등록한 학원을 조회한다. |
| `GET /academies/{id}` | 현재 신청서와 상태, 버전을 확인한다. |
| `PUT /academies/{id}` | `rowVersion`, `details`, `confirmReverification`을 보낸다. 전체 입력을 교체한다. |
| `DELETE /academies/{id}` | 본문에 `rowVersion`을 담아 검수 제출 이력과 구인 공고가 모두 없는 학원만 삭제한다. |
| `POST /academies/{id}/verifications` | `rowVersion`, `verificationVersion`을 확인하고 검수를 신청한다. |
| `GET /academies/{id}/verifications` | 회차별 결과와 공개 사유를 본다. |
| `GET /academies/{id}/verifications/{reviewId}` | 과거 제출 시점의 입력을 본다. |

`details`는 구분 이름 `alias`, 학원명 `name`, 지역 `regionId`, 상세 주소 `address`, 담당자 연락처 `contact`, 사업자등록번호 `businessId`, 대표자명 `representativeName`, 개업일 `openedOn`을 담는다. 날짜는 YYYY-MM-DD다. 검수 시 구분 이름 외의 값은 필수다. 사업자등록번호는 자릿수와 형식만 검사한다.

검수 대기 중에는 검수 대상 정보를 바꿀 수 없다. 승인 뒤 학원명·소재지·사업자 정보를 바꾸면 `confirmReverification=true`를 확인하고 수정과 동시에 재검수를 접수한다. 별도 신청 요청은 필요 없다. 구분 이름이나 담당자 연락처만 바뀌면 재검수하지 않는다. 연락처 변경 시 공개 정보 버전을 올리고 `AcademyChanged`를 통해 기존 원장 측 공개 동의를 종료한다.

학원 삭제 시 `AcademyDeletionRequested`를 받은 구인 모듈이 같은 트랜잭션에서 공고를 확인한다. 공고가 남아 있으면 `409 JOB_REQUEST_EXISTS`로 답한다. [구인 공고 초안](job-api.md)을 모두 삭제한 뒤 학원 삭제를 다시 요청한다. 학원을 삭제하면서 공고를 함께 지우지 않는다.

## 신청 유형과 회차

서버가 검수 묶음을 시작할 때 `verificationType`을 정한다. 요청에는 유형을 보내지 않는다. 유형은 신청 이유이고 `status`는 해당 회차의 처리 결과다.

| 상황 | verificationType | roundNo |
|---|---|---|
| 해당 학원의 첫 신청 | `INITIAL` | 1 |
| 승인 후 주요 정보 수정으로 자동 접수 | `REVERIFICATION` | 1 |
| 반려 후 다시 신청 | `REAPPLICATION` | 1 |
| 보완 요청 후 다시 제출 | 직전 유형 유지 | 직전 회차 + 1 |

대기 중인 같은 신청을 다시 보내면 기존 접수증의 ID·유형·회차를 돌려준다. 이전 버전과의 충돌은 기존대로 409로 처리한다.

| 응답 | 유형 위치 |
|---|---|
| 원장 `POST /academies/{id}/verifications` | `verificationType` |
| 원장 `GET /academies/{id}/verifications` | `items[].verificationType` |
| 운영자 `GET /admin/academy-verifications` | `items[].verificationType` |
| 운영자 `GET /admin/academy-verifications/{id}` | `review.verificationType` |
| 운영자 `GET /admin/academy-verifications/{id}/history` | `items[].verificationType` |

원장과 운영자의 이력 항목 예시다. 재검수 중 보완한 신청이 승인되면 화면에 **재검수 2차 · 승인**으로 표시한다.

```json
{
  "id": "1b01106a-faa2-477a-aa2d-cfdf10077d6a",
  "verificationType": "REVERIFICATION",
  "roundNo": 2,
  "submittedAt": "2026-12-23T08:00:00Z",
  "status": "APPROVED",
  "reason": "검수 완료"
}
```

회차가 같아도 서로 다른 신청일 수 있으므로 `id`로 항목을 구별한다. 원장의 제출 사본 API는 기존처럼 입력값만 반환한다. 학원 수정 후 신청 유형이 필요하면 이력을 다시 조회한다.

## 운영자

- `GET /admin/academy-verifications?status=PENDING`에서 회차 번호와 상태를 조회한다. 목록에는 신청자 정보가 없다.
- `GET /admin/academy-verifications/{id}`에서 신청 사본과 `academyVersion`을 읽는다. `/{id}/history`에서 같은 학원의 회차를 찾아 비교한다. 두 조회 모두 감사 이력을 남긴다.
- `POST /admin/academy-verifications/{id}/decide`에 `rowVersion`, `academyVersion`, `decision`을 보낸다. 결정에는 `status`(APPROVED, SUPPLEMENT_REQUESTED, REJECTED), `checkBasicInfo`, `checkBusiness`, `checkAuthority`, `reason`과 선택 사항인 `internalNote`가 있다. 세 항목을 모두 확인해야 승인된다. 국세청 대조는 운영자가 직접 한다.
- 심사 결과와 `VERIFICATION_RESULT` 알림, 채널별 발송 대기, 감사 이력을 함께 저장한다. 알림함에는 항상 남긴다. [검수 결과 이메일](notification-settings-api.md)은 선택 수신 설정과 무관하게 활성 회원의 인증된 주소로만 발송한다.

## 첫 운영자 준비

운영 DB 관리자가 별도 절차로 확인한 전용 이메일을 사용한다. 공개 가입으로 OPERATOR 역할을 선택할 수 없다. 기존 원장·강사를 운영자로 전환하지 않는다.

1. 본인과 이메일 소유를 별도로 확인하고 기존 로그인 수단과 중복되지 않는지 확인한다.
2. 승인된 관리자 경로에서 한 트랜잭션으로 `account`에 신규 OPERATOR·ACTIVE와 확인한 이메일, 확인 시각, 최초 정보 버전을 저장하고, `auth_identity`에 같은 계정의 EMAIL 로그인 수단, 같은 확인 시각, 자격 버전 1을 추가한다. 비밀번호는 관리 도구가 생성한 고엔트로피 임의 값의 Spring Security bcrypt 해시만 기록하고 임의 값은 폐기한다. 공유 초기 비밀번호나 자동 생성 계정은 두지 않는다.
3. 소유자가 비밀번호 재설정 메일로 직접 비밀번호를 정한 뒤 운영 화면 접근과 감사 기록을 확인한다. 전용 메일 발신 준비 전에는 운영 계정을 활성화하지 않는다. 운영 DB 계정 생성은 이 코드 배포에 포함되지 않는다.
