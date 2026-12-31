# 바톤 ERD v3

2026-12-31 · PostgreSQL 업무 테이블 **30개** · 컬럼 **314개** · 외래 키 제약 **62개**

[Flyway SQL](../src/main/resources/db/migration) 33개를 기준으로 합니다. [ERDCloud 바톤 MVP v3](https://www.erdcloud.com/d/DFQ3AJp5va8Kkfv8E)는 개인정보 파기 변경 전 도면입니다. 최신 항목은 [테이블 목록](#2-한눈에-보기)과 [보관 기준](privacy-retention.md)을 봅니다. 로그인 기기 기록은 Redis에서 관리합니다.

[이전 도면(304개 컬럼)](https://www.erdcloud.com/d/Mpda2qQJioX3scryQ)은 변경 전 구조를 확인할 때만 사용합니다.

도면에서 보이는 61개 참조 중 `auth_challenge.identity_id`는 단독으로도, `account_id`와 함께도 로그인 수단을 참조합니다. 같은 연결선에 DB 제약 두 개가 대응합니다. [복합 외래 키 4개](#5-여러-칸에-걸친-제약)는 각 컬럼 조합을 함께 확인합니다.

서비스 소개는 [프로젝트 개요](project-overview.md), 기능 목록은 [기능 요구사항](functional-requirements.md), 처리 흐름은 [시퀀스 다이어그램](sequence/README.md)을 봅니다.

## 1. 읽는 방법

- **테이블**은 같은 종류의 데이터를 모아 둔 표이고, **칸**은 그 표의 항목입니다. 예: `account`(회원) 테이블의 `email`(이메일) 칸.
- **PK**(기본 키)는 한 줄을 구분하는 값입니다. **FK**(외래 키)는 다른 테이블의 줄을 가리키는 값이며 `FK → account.id`처럼 가리키는 곳을 적었습니다.
- **필수**는 반드시 값이 있어야 하는 칸(`NOT NULL`), **선택**은 비워 둘 수 있는 칸입니다.
- 타입: `UUID`(고유 식별자), `TEXT`(글자), `INTEGER`·`BIGINT`·`SMALLINT`(정수), `BOOLEAN`(참/거짓), `DATE`(날짜), `TIMESTAMPTZ`(시간대가 있는 일시), `JSONB`(구조가 있는 데이터), `TEXT[]`(글자 목록), `BYTEA`(바이트 값).
- 값 목록은 `OWNER(원장) / INSTRUCTOR(강사)`처럼 "저장하는 값(뜻)" 형태로 적었습니다.
- 그림에서 `||--o{`는 "하나에 여러 개", `||--o|`는 "하나에 하나 이하", 왼쪽이 `|o`이면 가리키는 대상이 없어도 된다는 뜻입니다.

## 2. 한눈에 보기

| 영역 | 테이블 | 이름 | 칸 수 |
| --- | --- | --- | --- |
| 회원·로그인·학원 | [`account`](#account-회원) | 회원 | 17 |
|  | [`auth_identity`](#auth_identity-로그인-수단) | 로그인 수단 | 8 |
|  | [`auth_challenge`](#auth_challenge-일회성-인증) | 일회성 인증 | 11 |
|  | [`terms_acceptance`](#terms_acceptance-약관-동의-이력) | 약관 동의 이력 | 6 |
|  | [`academy`](#academy-학원) | 학원 | 18 |
|  | [`verification_case`](#verification_case-항목별-검수) | 항목별 검수 | 22 |
| 구인 조건 | [`job_request`](#job_request-구인-공고) | 구인 공고 | 28 |
|  | [`job_subject`](#job_subject-구인-과목) | 구인 과목 | 2 |
|  | [`job_grade`](#job_grade-구인-수강-대상) | 구인 수강 대상 | 2 |
|  | [`job_slot`](#job_slot-구인-근무-시간) | 구인 근무 시간 | 5 |
|  | [`job_event`](#job_event-모집조건-변경-이력) | 모집·조건 변경 이력 | 7 |
|  | [`region`](#region-지역-코드) | 지역 코드 | 4 |
| 강사 조건 | [`instructor_profile`](#instructor_profile-강사-프로필) | 강사 프로필 | 20 |
|  | [`instructor_region`](#instructor_region-출근-가능-지역) | 출근 가능 지역 | 2 |
|  | [`instructor_slot`](#instructor_slot-강사-가능-시간) | 강사 가능 시간 | 5 |
|  | [`instructor_subject_grade`](#instructor_subject_grade-강사-과목별-담당-대상) | 강사 과목별 담당 대상 | 3 |
|  | [`instructor_excluded_academy`](#instructor_excluded_academy-제외할-학원) | 제외할 학원 | 8 |
| 매칭·추천 회차·결과 | [`match_case`](#match_case-매칭) | 매칭 | 19 |
|  | [`match_round`](#match_round-추천-회차) | 추천 회차 | 18 |
|  | [`progress_event`](#progress_event-상담진행-이력) | 상담·진행 이력 | 8 |
| 면접·정보 공개 | [`interview`](#interview-첫-면접) | 첫 면접 | 12 |
|  | [`interview_slot`](#interview_slot-면접-후보-일정) | 면접 후보 일정 | 7 |
|  | [`disclosure_consent`](#disclosure_consent-정보-공개-동의) | 정보 공개 동의 | 11 |
| 보호·알림 | [`account_block`](#account_block-회원-간-차단) | 회원 간 차단 | 5 |
|  | [`account_sanction`](#account_sanction-회원-제재) | 회원 제재 | 11 |
|  | [`abuse_report`](#abuse_report-신고) | 신고 | 23 |
|  | [`report_number_counter`](#report_number_counter-신고-번호-순번) | 신고 번호 순번 | 2 |
|  | [`audit_event`](#audit_event-접근운영-감사) | 접근·운영 감사 | 8 |
|  | [`notification`](#notification-알림) | 알림 | 10 |
|  | [`notification_delivery`](#notification_delivery-알림-발송) | 알림 발송 | 12 |

## 3. 핵심 설계 규칙

설계 전체에 걸쳐 지키는 규칙입니다. 검토 기준은 "이 단계에서 누가 상대방의 어떤 정보를 볼 수 있는가?"입니다.

### 비공개 원칙

- 상대의 이름, 학원명, 연락처, 주소는 **면접 일정 확정과 양쪽의 정보 공개 동의**가 모두 있어야 보여 줍니다. 열람 권한을 따로 저장하지 않고, 볼 때마다 `disclosure_consent`(동의), `interview`(일정), 정보 버전, 회원 상태를 다시 확인합니다.
- 사업자등록번호(`academy.business_id`), 대표자 이름, 개업일자는 원장 본인과 운영자만 봅니다.
- 원장이 공개하는 연락처는 `academy.contact`(담당자 연락처)입니다. 원장 개인 전화번호(`account.phone`)는 공개하지 않습니다.
- 거절은 즉시 종료로 알립니다. 상대의 응답 내역과 구체적인 사유는 보여 주지 않습니다. 결과를 알리는 시점으로 거절을 짐작할 수 있습니다.
- 상대에게 보이는 번호는 매칭마다 붙는 6자리 `match_no` 하나입니다. 사람 단위로 보이는 번호는 두지 않습니다.
- 강사가 학원을 제외해 매칭이 끝나도 학원에는 제외 사실을 알리지 않습니다. 거절·면접 취소와 같은 방식으로만 안내하고, 실제 사유는 운영자만 보는 `progress_event`에 남깁니다.

### 버전으로 바뀐 것을 알아채기

| 칸 | 올리는 때 | 쓰는 곳 |
| --- | --- | --- |
| `auth_identity.credential_version` | 비밀번호를 바꿀 때 | 로그인할 때의 값과 다르면 그 로그인을 거절합니다. 그래서 비밀번호를 바꾸면 다른 기기의 로그인이 끊깁니다 |
| `academy.verification_version` | 검수받는 학원 정보를 바꿀 때 | 승인받은 뒤 값이 달라지면 다시 검수합니다 |
| `academy.info_version`, `account.info_version` | 상대에게 공개되는 정보를 바꿀 때 | 동의했을 때의 값과 다르면 그 정보 공개 동의를 끝냅니다 |
| `job_request.condition_version`, `instructor_profile.condition_version` | 추천 결과를 바꿀 수 있는 조건을 바꿀 때 | 진행 중인 추천에 다시 묻고, 지나간 추천 회차에는 당시 버전을 남깁니다 |
| `interview.schedule_version` | 면접 일정을 다시 잡을 때 | 이전 일정에 한 확인과 동의를 쓰지 않게 합니다 |

### 매칭

- 서버가 조건이 맞는 공고와 강사를 찾아 양쪽에 동시에 추천합니다. 공고와 강사의 조합 하나가 `match_case` 한 줄이며, 다시 추천되어도 같은 줄과 같은 번호를 씁니다.
- 양쪽에 면접 의사를 한 번 물은 기록이 `match_round` 한 줄입니다. 한 매칭에서 열려 있는 회차는 하나뿐입니다.
- 한쪽이 거절하면 즉시, 무응답이면 기한에 회차와 매칭을 닫습니다. 모집 중인 공고에 자리가 비면 다른 후보를 바로 찾습니다. 같은 조합은 거절 시각 또는 무응답 기한부터 기본 14일간 기다립니다. 종료 후 중요 조건이 바뀌면 대기 기간만 면제하고 자격은 다시 확인합니다.
- 면접이 잡힌 뒤 조건이 바뀌면 회차를 만들지 않습니다. 바꾼 항목이 양쪽 모두 필수이고 서로 맞지 않을 때만 면접을 취소합니다.
- 아직 열린 최신 회차만 다시 묻습니다. 이때 조건 저장, 기존 회차 종료, 새 회차 생성, 알림 생성을 한 트랜잭션(모두 성공하거나 모두 취소되는 처리 묶음)에서 처리합니다. 이메일 발송만 그 뒤에 합니다.
- `interview`(첫 면접)는 양쪽이 모두 면접을 희망한 시점에 만듭니다.
- 원장이 채용을 기록하면 모집을 종료할지 바로 묻고 강사에게 확인을 요청합니다. 동의하거나 기한(기본 2일)까지 답이 없으면 채용으로 확정합니다. 강사가 이의를 제기하거나 정지·탈퇴로 응답할 수 없으면 양측 동의를 종료하고 자동 확정을 중단합니다. 운영자가 양측에 직접 확인한 뒤 최종 결과를 기록합니다.

| [채용 처리](sequence/05-interviews/09b-hiring-confirm.md) | `hiring_outcome` | `match_case.state` | 처리 조건과 효과 |
| --- | --- | --- | --- |
| 원장 결정 보류 | `UNDECIDED` | `INTERVIEWING` | 강사 확인 기한을 시작하지 않습니다 |
| 강사 확인 대기 | `HIRED` | `INTERVIEWING` | 확인 기한이 있으며 확정·이의 시각은 비어 있습니다 |
| 강사 이의 접수 | `UNDER_REVIEW` | `INTERVIEWING` | 이의 시각 기록, 양측 동의 종료, 자동 확정·일반 결과 수정 금지 |
| 최종 채용 | `HIRED` | `CLOSED` | 동의·무응답 확정 또는 운영자 결정. 채용 확정 시각을 기록합니다 |
| 최종 미채용 | `NOT_HIRED` | `CLOSED` | 원장 기록 또는 운영자 결정. 양측 동의를 종료합니다 |

최종 결과와 `close_reason`을 일치시키고 `closed_at`을 기록합니다. 이의 처리 시 최초 보고자와 이의 시각은 보존하고, 별도로 운영자 처리 시각과 진행 이력을 남깁니다. 운영자 확인 뒤에도 과거 동의와 종료한 모집은 되살리지 않습니다. 양측 동의가 유효해도 채용 확정 시각부터 7일이 지나면 연락처를 공개하지 않습니다.

### 제외할 학원

- 강사가 등록한 학원과 이름·지역(시·군·구)이 모두 같거나, 전화번호가 학원의 담당자 연락처와 같으면 서버 자동 추천과 운영자 직접 추천에서 서로 제외합니다. 이름이 같은 학원이 다른 지역에도 있을 수 있어(프랜차이즈) 이름만으로는 제외하지 않습니다.
- 게시판·검색·공고 상세는 그대로 보여 주고 제외한 학원의 공고라는 표시도 하지 않습니다. 숨기면 강사가 익명 공고가 어느 학원의 것인지 알아낼 수 있기 때문입니다.
- 등록하면 그 학원과 진행 중인 매칭(응답 대기, 일정 조율, 일정 확정)을 같은 트랜잭션에서 끝냅니다. 이미 진행한 면접의 기록은 남깁니다.
- 제외를 해제하면 일반 추천 규칙에 따라 다시 추천될 수 있습니다. 끝난 매칭과 취소된 면접은 되살리지 않습니다.
- 회원 간 차단(`account_block`)과는 역할이 다르며 따로 둡니다.

### 모집 상태

- 모집 마감 시각이 지난 공고는 서버가 모집 중지(`PAUSED`)로 바꿉니다. 자동으로 종료하지 않으며, 원장이 마감을 늘린 뒤 재개합니다.
- 인증된 학원이 다시 검수받는 동안에는 모집 중 공고를 유지하고 기존 추천 응답, 익명 일정 조회·취소를 허용합니다. 새 추천과 일정 조율·확정, [정보 공개](interview-api.md)는 재승인까지 보류합니다.

### 잠금

같은 데이터를 둘이 동시에 고칠 때 한쪽의 변경이 사라지지 않게 하는 방법입니다.

| 방식 | 대상 | 동작 |
| --- | --- | --- |
| 비관적 잠금 (줄 잠금) | `auth_identity`, `auth_challenge` | 이메일 인증 완료와 재발송은 같은 로그인 수단을 먼저 잠급니다. 인증을 완료할 때는 요청도 잠그고 검사한 뒤 남은 이메일 링크를 닫습니다 |
| 낙관적 잠금 (`row_version` 칸) | `account`, `academy`, `verification_case`, `abuse_report`, `job_request` | 저장할 때마다 값을 1씩 올리고, 읽었을 때의 값과 다르면 저장을 거절합니다. 둘 이상(본인과 운영자, 원장과 서버 등)이 함께 고치는 테이블에만 둡니다 |
| 비관적 잠금 (줄 잠금) | `match_case`, `notification_delivery`, `instructor_profile` | 처리하는 동안 그 줄을 잠가 다른 처리가 기다리게 합니다. 매칭은 `match_case` 줄을 잠근 뒤 추천 회차·면접·정보 공개 동의를 함께 고치고, 알림 발송 작업은 보낼 줄을 잠그고 가져갑니다. 추천 저장과 학원 제외 등록은 그 강사의 `instructor_profile` 줄을 먼저 잠가 둘이 겹치지 않게 합니다 |

### 삭제 규칙

- 다른 줄이 가리키고 있는 줄은 기본으로 삭제를 거절합니다.
- 구인 공고 초안이 남아 있는 학원은 삭제할 수 없습니다. 원장이 초안을 먼저 지워야 합니다.
- 구인 공고 초안(`DRAFT`)은 원장이 삭제할 수 있습니다.

### 테이블을 만들지 않은 것

- **로그인 기록**은 PostgreSQL이 아니라 Redis에 둡니다. 자세한 내용은 [6장](#6-postgresql에-두지-않는-것)에 있습니다.
- **서버 설정값**(첫 추천 응답 기간, 조건 변경 뒤 응답 기간, 재추천 대기 기간, 결과 기록 요청까지의 기간, 채용 확인 기간, 공고당 자동 추천 수)은 테이블이 아니라 서버 설정으로 둡니다.
- **첫 버전에서 제외**: 결제·이용권, 이력서, 학원 인증 서류 파일, 신고 첨부 파일.

## 4. 테이블 상세

### 4-1. 회원·로그인·학원

회원 계정, 로그인 수단, 약관 동의, 학원과 학원 인증 심사를 담습니다.

```mermaid
erDiagram
    account ||--o| auth_identity : "account_id"
    account |o--o{ auth_challenge : "account_id"
    auth_identity |o--o{ auth_challenge : "identity_id"
    account ||--o{ terms_acceptance : "account_id"
    account ||--o{ academy : "owner_id"
    region |o--o{ academy : "region_id"
    academy |o--o{ verification_case : "academy_id"
    instructor_profile |o--o{ verification_case : "instructor_id"
    verification_case ||--o{ verification_case : "root_case_id"
    account |o--o{ verification_case : "reviewed_by"
```

#### account (회원)

바톤을 사용하는 한 사람입니다. 실명·전화번호도 회원 데이터에 보관하고 외부 응답은 용도별로 허용 필드만 구성합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 회원 ID | UUID | PK | 필수 |  |
| `role` | 회원 역할 | TEXT |  | 필수 | OWNER(원장) / INSTRUCTOR(강사) / OPERATOR(운영자) |
| `status` | 이용 상태 | TEXT |  | 필수 | ACTIVE(정상) / SUSPENDED(정지) / WITHDRAWN(탈퇴)<br>SUSPENDED이면 요청을 처리할 때 account_sanction에 지금 유효한 정지가 있는지 확인합니다. 유효한 정지는 종류가 SUSPENSION이고 조기 해제되지 않았으며 예정 종료 시각이 없거나 아직 지나지 않은 기록입니다. 정지 이력이 있고 유효한 정지가 없으면 ACTIVE로 고치고 계속 진행합니다. 정지 이력 누락 시 이용을 제한합니다.<br>이메일 인증 전에도 ACTIVE입니다. 인증 여부는 auth_identity.verified_at으로 구분합니다. |
| `name` | 성명 | TEXT |  | 선택 |  |
| `phone` | 연락처 | TEXT |  | 선택 |  |
| `phone_verified_at` | 연락처 인증 시각 | TIMESTAMPTZ |  | 선택 | 출시 버전에서는 문자 인증을 하지 않아 비워 둡니다. 정보 공개 자격 검사에 쓰지 않습니다. |
| `email` | 이메일 | TEXT |  | 선택 | 외부 알림을 보내는 주소입니다. 소셜 가입 때 공급자가 제공한 주소를 저장할 수 있고 가입 후에는 본인이 새 주소를 인증해 교체할 수 있습니다. 이메일 가입은 로그인에 쓰는 주소를 저장합니다. |
| `email_verified_at` | 이메일 확인 시각 | TIMESTAMPTZ |  | 선택 | 알림 이메일을 확인한 시각입니다. 소셜 가입 때 공급자가 인증을 확인한 경우 또는 바톤에서 알림 주소 확인을 마쳤을 때 기록합니다. 로그인 이메일을 인증할 때 두 주소가 같고 이 칸이 비어 있으면 함께 기록합니다. |
| `notify_new_match` | 새 추천 알림 수신 | BOOLEAN |  | 필수 (기본값 true) | 알림 설정의 "새 추천 도착"입니다. |
| `notify_interview_change` | 면접 일정 변경 알림 수신 | BOOLEAN |  | 필수 (기본값 true) | 알림 설정의 "면접 일정 변경"입니다. |
| `notify_email` | 이메일 알림 수신 | BOOLEAN |  | 필수 (기본값 true) | 알림 설정의 받는 방법 "이메일 알림"입니다. 계정·인증 안내는 이 값과 관계없이 항상 보냅니다. |
| `info_version` | 개인정보 버전 | INTEGER |  | 필수 | 가입할 때 1로 시작하고, 상대에게 공개되는 정보를 바꿀 때 1씩 올립니다. |
| `row_version` | 잠금 버전 | BIGINT |  | 필수 (기본값 0) | 같은 줄을 둘이 동시에 고칠 때 나중에 저장한 쪽이 앞선 저장을 모르고 덮어쓰지 않게 막는 값입니다(낙관적 잠금). 저장할 때마다 1씩 올리고, 읽었을 때의 값과 다르면 저장을 거절합니다. 이 테이블은 회원 본인과 운영자(정지·제재)가 함께 고칩니다.<br>업무에서 쓰는 버전(info_version, condition_version, verification_version 등)과는 다른 값이며 화면에 보여 주지 않습니다. |
| `created_at` | 가입 시각 | TIMESTAMPTZ |  | 필수 |  |
| `updated_at` | 변경 시각 | TIMESTAMPTZ |  | 필수 |  |
| `withdrawn_at` | 탈퇴 시각 | TIMESTAMPTZ |  | 선택 |  |
| `erased_at` | 회원 원문 파기 시각 | TIMESTAMPTZ |  | 선택 | 인증 수단과 업무 사본까지 정리한 시각입니다. 별도로 진행하는 신고의 만료 시각은 신고에서 관리합니다. |

#### auth_identity (로그인 수단)

회원이 가입할 때 선택한 구글·카카오·네이버·이메일 로그인 수단 한 건입니다. 소셜 공급자의 사용자 ID와 이메일 로그인 식별자를 구분합니다. MVP에서는 로그인 수단 추가·연결과 회원 계정 통합을 제공하지 않습니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 로그인 수단 ID | UUID | PK | 필수 | 제약: `UNIQUE (account_id, id)` |
| `account_id` | 회원 ID | UUID | FK → `account.id` | 필수 | MVP에서는 회원당 가입 시 선택한 로그인 수단 한 개만 허용합니다.<br>제약: `UNIQUE (account_id)`<br>제약: `UNIQUE (account_id, id)` |
| `provider` | 로그인 공급자 | TEXT |  | 필수 | GOOGLE / KAKAO / NAVER / EMAIL<br>제약: `UNIQUE (provider, provider_subject)` |
| `provider_subject` | 공급자 회원 식별자 | TEXT |  | 필수 | 소셜 로그인은 공급자가 검증한 고유 회원 ID를 저장합니다. 이메일 로그인은 주소 앞뒤의 공백을 지우고 소문자로 바꿔 저장합니다.<br>제약: `UNIQUE (provider, provider_subject)` |
| `password_hash` | 비밀번호 해시 | TEXT |  | 선택 | EMAIL 로그인 수단에서는 필수입니다. 소셜 로그인에서는 NULL입니다.<br>원문 비밀번호를 저장하지 않습니다. bcrypt 해시이며 앞에 방식 표시(`{bcrypt}`)를 붙입니다. 비밀번호는 8자 이상, 72바이트 이하입니다.<br>제약: `CHECK ((provider = 'EMAIL') = (password_hash IS NOT NULL))` |
| `credential_version` | 자격 증명 버전 | INTEGER |  | 필수 (기본값 1) | 비밀번호를 바꿀 때만 1씩 올립니다. 로그인할 때의 값을 access 토큰과 Redis 로그인 기록에 넣고, 요청마다 현재 값과 비교해 다르면 거절합니다. 그래서 비밀번호를 바꾸면 다른 기기의 로그인이 모두 끊깁니다.<br>정지·탈퇴는 이 값을 올리지 않고 회원 상태 검사로 막습니다. 정지는 account.status가 SUSPENDED일 때 account_sanction의 유효한 정지를 함께 확인합니다.<br>제약: `CHECK (credential_version >= 1)` |
| `verified_at` | 인증 완료 시각 | TIMESTAMPTZ |  | 선택 | 이메일 로그인은 인증을 마친 시각, 소셜 로그인은 신원 확인을 거쳐 가입한 시각입니다. 알림 주소의 인증은 `account.email_verified_at`으로 판단합니다. |
| `created_at` | 등록 시각 | TIMESTAMPTZ |  | 필수 | 가입 시 선택한 로그인 수단을 등록한 시각입니다. |

#### auth_challenge (일회성 인증)

가입 이메일·알림 이메일·비밀번호 재설정·전화번호 확인 요청 한 건입니다. 사용 완료·만료·실패 횟수를 추적합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 인증 요청 ID | UUID | PK | 필수 |  |
| `account_id` | 요청 회원 ID | UUID | FK → `account.id` | 선택 |  |
| `identity_id` | 대상 로그인 수단 | UUID | FK → `auth_identity.id` | 선택 | `account_id`와 함께 같은 회원의 로그인 수단인지도 검사합니다. |
| `purpose` | 인증 목적 | TEXT |  | 필수 | EMAIL_VERIFY(가입 이메일 확인) / NOTIFICATION_EMAIL_VERIFY(소셜 회원의 알림 주소 확인) / PASSWORD_RESET(비밀번호 재설정) / PHONE_VERIFY(전화번호 확인, 출시 이후) |
| `target` | 인증 대상 | TEXT |  | 필수 | 알림 주소 확인은 변경할 이메일을 저장합니다. 확인 요청으로 주소를 다시 받지 않습니다. |
| `secret_digest` | 일회성 비밀 해시 | BYTEA |  | 필수 | 링크에 넣는 토큰 원문의 SHA-256 해시입니다. 원문은 저장하지 않습니다. |
| `failed_attempts` | 실패 횟수 | INTEGER |  | 필수 |  |
| `created_at` | 발급 시각 | TIMESTAMPTZ |  | 필수 |  |
| `expires_at` | 만료 시각 | TIMESTAMPTZ |  | 필수 | 가입·알림 이메일 확인은 발급 뒤 24시간, 비밀번호 재설정은 30분입니다. |
| `consumed_at` | 사용 완료 시각 | TIMESTAMPTZ |  | 선택 |  |
| `invalidated_at` | 무효화 시각 | TIMESTAMPTZ |  | 선택 |  |

#### terms_acceptance (약관 동의 이력)

한 사용자가 특정 종류·버전의 약관에 동의한 기록입니다. 재동의와 철회 이력을 보존합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 약관 동의 ID | UUID | PK | 필수 |  |
| `account_id` | 회원 ID | UUID | FK → `account.id` | 필수 |  |
| `terms_type` | 약관 종류 | TEXT |  | 필수 | SERVICE_TERMS(서비스 이용약관, 필수) / PRIVACY_POLICY(개인정보 처리방침, 필수) / MARKETING_EMAIL(소식·제안 이메일 수신, 선택) |
| `terms_version` | 약관 버전 | TEXT |  | 필수 | 가입자가 화면에서 본 약관의 버전입니다. 첫 버전은 `0.1`입니다. |
| `agreed_at` | 동의 시각 | TIMESTAMPTZ |  | 필수 |  |
| `withdrawn_at` | 철회 시각 | TIMESTAMPTZ |  | 선택 |  |

#### academy (학원)

학원 한 곳의 소유자·소재지·검수 상태와 비공개 원본입니다. 검수받는 정보를 바꾸면 verification_version을, 상대에게 공개되는 정보를 바꾸면 info_version을 올립니다. 원장 한 명이 학원을 여러 곳 등록할 수 있고 학원마다 따로 검수합니다. 재검수에 들어가면 기존 공개 동의를 종료합니다. [재검수 중 모집과 면접](#모집-상태)은 동작별로 권한이 달라집니다. 구인 공고 초안이 남아 있는 학원은 삭제할 수 없습니다. 초안을 먼저 지워야 합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 학원 ID | UUID | PK | 필수 |  |
| `owner_id` | 책임 원장 ID | UUID | FK → `account.id` | 필수 |  |
| `region_id` | 소재 지역 ID | TEXT | FK → `region.id` | 선택 |  |
| `alias` | 학원 구분 이름 | TEXT |  | 선택 | 원장이 자기 학원들을 구분하려고 붙이는 이름입니다(예: 본원, 2호점, 인동별관). 학원 전환 메뉴와 원장 화면의 공고 번호 옆에만 보이며 강사에게는 공개하지 않습니다. 비어 있으면 학원명을 대신 보여 줍니다. |
| `name` | 학원명 | TEXT |  | 선택 |  |
| `name_key` | 비교용 학원명 | TEXT |  | 선택 | 학원명에서 공백·기호와 끝의 "학원"·"교습소"를 떼어 낸 값입니다. 학원명을 저장할 때 서버가 함께 만듭니다. 강사가 등록한 제외할 학원(instructor_excluded_academy.name_key)과 대조하는 데만 쓰고 화면에 보여 주지 않습니다. |
| `contact` | 학원 연락처 | TEXT |  | 선택 | 원장이 입력하는 담당자 연락처입니다. 면접이 확정되고 양쪽이 공개에 동의하면 강사에게 공개됩니다. 원장 개인 전화번호(account.phone)는 공개하지 않습니다. |
| `contact_key` | 비교용 연락처 | TEXT |  | 선택 | 담당자 연락처(contact)에서 숫자만 남긴 값입니다. 강사가 등록한 제외할 학원의 전화번호(instructor_excluded_academy.phone_key)와 대조하는 데만 쓰고 화면에 보여 주지 않습니다. |
| `address` | 상세 주소 | TEXT |  | 선택 | 학원 상세 주소입니다. 익명 공고에는 보여 주지 않습니다. 면접 장소를 따로 정하지 않으면 이 주소가 면접 장소가 됩니다. |
| `business_id` | 사업자등록번호 | TEXT |  | 선택 | 사업자등록번호입니다. 원장 본인과 운영자만 볼 수 있고 강사에게는 어떤 단계에서도 공개하지 않습니다. 인증 신청 시 필수입니다. |
| `representative_name` | 대표자 이름 | TEXT |  | 선택 | 사업자등록증에 적힌 대표자 이름입니다. 운영자가 사업자등록번호·대표자 이름·개업일자를 국세청 정보와 대조합니다. 원장 본인과 운영자만 볼 수 있고 강사에게는 공개하지 않습니다. 인증 신청 시 필수입니다. |
| `opened_on` | 개업일자 | DATE |  | 선택 | 사업자등록증에 적힌 개업일자입니다. 원장 본인과 운영자만 볼 수 있고 강사에게는 공개하지 않습니다. 인증 신청 시 필수입니다. |
| `verification_status` | 검수 상태 | TEXT |  | 필수 | NOT_SUBMITTED(새 학원·미제출) / PENDING(인증 대기) / SUPPLEMENT_REQUESTED(보완 요청) / APPROVED(인증 완료) / REJECTED(반려). APPROVED인 학원만 모집을 시작할 수 있습니다. |
| `verification_version` | 검수 정보 버전 | INTEGER |  | 필수 (기본값 1) | 검수받는 정보(학원명, 소재 지역·상세 주소, 사업자등록번호, 대표자 이름, 개업일자)를 바꿀 때 1씩 올립니다. verification_case.subject_version에 신청 당시 값을 남기며, 승인 뒤 이 값이 달라지면 다시 검수합니다. 담당자 연락처만 바꾸면 올리지 않습니다.<br>제약: `CHECK (verification_version >= 1)` |
| `info_version` | 공개 정보 버전 | INTEGER |  | 필수 | 상대에게 공개되는 정보(학원명, 학원 연락처, 상세 주소)를 바꿀 때 1씩 올립니다. disclosure_consent.academy_info_version과 다르면 해당 동의를 종료합니다. |
| `row_version` | 잠금 버전 | BIGINT |  | 필수 (기본값 0) | 같은 줄을 둘이 동시에 고칠 때 나중에 저장한 쪽이 앞선 저장을 모르고 덮어쓰지 않게 막는 값입니다(낙관적 잠금). 저장할 때마다 1씩 올리고, 읽었을 때의 값과 다르면 저장을 거절합니다. 이 테이블은 원장의 수정과 운영자의 검수 처리가 겹칠 수 있습니다.<br>업무에서 쓰는 버전(info_version, condition_version, verification_version 등)과는 다른 값이며 화면에 보여 주지 않습니다. |
| `created_at` | 등록 시각 | TIMESTAMPTZ |  | 필수 |  |
| `updated_at` | 변경 시각 | TIMESTAMPTZ |  | 필수 |  |

#### verification_case (항목별 검수)

학원 검수는 [신청 유형과 회차](academy-api.md#신청-유형과-회차)를 함께 보관합니다. 학원별로 새 묶음의 1차에서 유형을 정하고, 보완 회차에는 같은 값을 저장합니다. 이후 심사 결과가 바뀌어도 신청 유형은 유지합니다.

[이관 스크립트](../src/main/resources/db/migration/academy/V20261224005109__add_academy_verification_type.sql)는 이전 묶음의 마지막 결과를 기준으로 기존 회차의 유형을 채웁니다. 제출 순서나 회차 연결을 확인할 수 없으면 해당 마이그레이션을 중단합니다. 구버전 앱으로 복귀할 때 새 칸이 없는 학원 신청은 삽입 시점에만 `verification_type_for_legacy_insert` 트리거가 유형을 채웁니다.

학원 등록·담당 권한 또는 강사 본인·경력을 확인한 심사에서 신청 한 회차입니다. 보완 요청 뒤 다시 신청하면 같은 root_case_id로 새 줄을 만듭니다. 어느 정보 버전을 검수했는지와 신청 당시 입력값의 사본(submitted_snapshot)을 남깁니다. 서류 파일은 받지 않습니다. 운영자가 입력된 정보를 국세청 조회 결과와 대조합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 검수 ID | UUID | PK | 필수 |  |
| `academy_id` | 대상 학원 ID | UUID | FK → `academy.id` | 선택 |  |
| `instructor_id` | 대상 강사 ID | UUID | FK → `instructor_profile.account_id` | 선택 |  |
| `kind` | 검수 항목 | TEXT |  | 필수 | ACADEMY(학원 등록·담당 권한) / INSTRUCTOR(강사 본인·경력) |
| `verification_type` | 신청 유형 | TEXT |  | 학원 필수 | `INITIAL`(최초 인증) / `REVERIFICATION`(승인 후 주요 정보 변경) / `REAPPLICATION`(반려 후 재신청). 강사 검수는 NULL입니다. |
| `root_case_id` | 첫 제출 건 ID | UUID | FK → `verification_case.id` | 필수 | 같은 검수의 1차 제출 건을 가리킵니다. 1차 제출이면 자기 자신의 ID입니다.<br>제약: `UNIQUE (root_case_id, round_no)` |
| `round_no` | 제출 회차 | INTEGER |  | 필수 | 1차부터 시작합니다.<br>제약: `UNIQUE (root_case_id, round_no)`<br>제약: `CHECK (round_no >= 1)` |
| `subject_version` | 신청 정보 버전 | INTEGER |  | 필수 | 학원 검수에서는 신청 당시의 academy.verification_version입니다. 승인 뒤 학원의 현재 값과 다르면 재검수 대상입니다. |
| `submitted_snapshot` | 신청 당시 입력값 사본 | JSONB |  | 필수 | 신청할 때 입력되어 있던 검수 대상 정보를 서버가 그대로 보존한 사본입니다(학원 검수: 학원명, 소재 지역·상세 주소, 사업자등록번호, 대표자 이름, 개업일자). 이후 학원 정보가 바뀌어도 이 값은 바뀌지 않습니다. 운영자 화면에서 1차 신청과 재신청의 값을 비교해 보여 줄 때 씁니다.<br>신청자 본인과 운영자만 볼 수 있습니다. 원장 탈퇴 시 빈 객체로 바꿉니다. |
| `erased_at` | 검수 사본 파기 시각 | TIMESTAMPTZ |  | 선택 | 파기한 회차는 목록과 상세, 검수 대기열에서 제외합니다. |
| `status` | 심사 상태 | TEXT |  | 필수 | PENDING(검수 대기) / APPROVED(승인) / SUPPLEMENT_REQUESTED(보완 요청) / REJECTED(반려) |
| `check_basic_info` | 학원 기본정보 확인 | BOOLEAN |  | 필수 (기본값 false) | 검수 체크리스트 1. 학원명과 소재 지역이 신청 내용과 일치하는지 확인했는지입니다. 내부 검수용이며 이용자에게 보이는 인증 상태와 구분합니다. |
| `check_business` | 사업자 정보 확인 | BOOLEAN |  | 필수 (기본값 false) | 검수 체크리스트 2. 사업자등록번호·대표자 이름·개업일자가 국세청 정보와 일치하는지 확인했는지입니다. |
| `check_authority` | 담당자 운영 권한 확인 | BOOLEAN |  | 필수 (기본값 false) | 검수 체크리스트 3. 신청자가 이 학원의 운영자인지 확인했는지입니다. 필요하면 학원 대표 번호로 확인합니다. 서류 증빙은 받지 않습니다. |
| `subject_agreed_at` | 대상자 동의 시각 | TIMESTAMPTZ |  | 선택 |  |
| `notice_version` | 안내문 버전 | TEXT |  | 선택 |  |
| `submitted_at` | 신청 시각 | TIMESTAMPTZ |  | 필수 |  |
| `reviewed_by` | 심사자 ID | UUID | FK → `account.id` | 선택 |  |
| `reviewed_at` | 심사 시각 | TIMESTAMPTZ |  | 선택 |  |
| `reason` | 판단 사유 | TEXT |  | 선택 |  |
| `internal_note` | 내부 기록 | TEXT |  | 선택 | 운영자만 보는 검수 메모입니다. 신청자에게 보여 주는 판단 사유(reason)와 구분합니다. |
| `row_version` | 잠금 버전 | BIGINT |  | 필수 (기본값 0) | 같은 줄을 둘이 동시에 고칠 때 나중에 저장한 쪽이 앞선 저장을 모르고 덮어쓰지 않게 막는 값입니다(낙관적 잠금). 저장할 때마다 1씩 올리고, 읽었을 때의 값과 다르면 저장을 거절합니다. 이 테이블은 신청자의 재신청과 운영자의 심사가 겹칠 수 있습니다.<br>업무에서 쓰는 버전(info_version, condition_version, verification_version 등)과는 다른 값이며 화면에 보여 주지 않습니다. |

### 4-2. 구인 조건

구인 공고와 그 조건(지역, 과목, 수강 대상, 근무 시간), 공고의 변경 이력을 담습니다.

```mermaid
erDiagram
    academy ||--o{ job_request : "academy_id"
    region |o--o{ job_request : "work_region_id"
    job_request ||--o{ job_subject : "job_request_id"
    job_request ||--o{ job_grade : "job_request_id"
    job_request ||--o{ job_slot : "job_request_id"
    job_request ||--o{ job_event : "job_request_id"
    account |o--o{ job_event : "actor_id"
    region |o--o{ region : "parent_id"
```

#### job_request (구인 공고)

학원 한 곳의 채용 수요 한 건입니다. 서버가 이 조건과 맞는 강사를 찾아 양쪽에 동시에 추천합니다. 중요 조건(과목·수강 대상·지역·요일·시간·기간·급여·경력·수업 외 업무)을 고치면 조건 버전을 올리고 job_event에 남깁니다. 모집 마감 시각(closes_at)이 지나면 서버가 모집 중지(PAUSED)로 바꿉니다. 자동으로 종료하지 않으며, 원장이 마감을 늘린 뒤 모집을 재개할 수 있습니다. 초안(DRAFT)은 원장이 삭제할 수 있습니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 구인 ID | UUID | PK | 필수 |  |
| `academy_id` | 학원 ID | UUID | FK → `academy.id` | 필수 |  |
| `public_no` | 공고 번호 | INTEGER |  | 필수 | 순번으로 발급하며 화면에는 BT-1048처럼 BT-를 붙여 표시합니다. 게시판에 공개하지 않은 공고 번호로 조회하면 없는 공고와 같은 응답을 줍니다.<br>제약: `UNIQUE (public_no)` |
| `title` | 구인 제목 | TEXT |  | 선택 | 저장 전에 연락처·학원명 포함 여부를 검사합니다. |
| `work_region_id` | 근무 지역 | TEXT | FK → `region.id` | 선택 |  |
| `status` | 모집 상태 | TEXT |  | 필수 | DRAFT(초안) / OPEN(모집 중) / PAUSED(모집 중지) / CLOSED(모집 종료)<br>OPEN은 인증이 승인된 학원의 공고만 가능합니다. PAUSED는 다시 OPEN으로 돌아갈 수 있고 CLOSED는 최종입니다.<br>모집 마감 시각이 지나면 서버가 OPEN을 PAUSED로 바꿉니다. 마감 시각이 지난 채로는 다시 OPEN으로 바꿀 수 없고, 원장이 마감을 늘린 뒤 재개합니다.<br>재검수를 시작해도 기존 공고의 상태를 바꾸지 않습니다. 재승인 전까지 새 추천과 면접 일정 조율·확정, 정보 공개를 보류합니다. |
| `board_visible` | 게시판 공개 여부 | BOOLEAN |  | 필수 (기본값 false) | 공고 둘러보기에 올릴지 원장이 정합니다. 켜져 있고 모집 중일 때만 게시판에 보입니다. |
| `headcount` | 모집 인원 | INTEGER |  | 선택 |  |
| `work_type` | 근무 형태 | TEXT |  | 선택 |  |
| `other_subject_name` | 기타 과목명 | TEXT |  | 선택 | job_subject에 기타 과목이 있을 때 직접 입력한 이름입니다. 기타 과목은 자동으로 일치 처리하지 않고 확인 필요로 표시합니다. 저장 전에 연락처·학원명 포함 여부를 검사합니다. |
| `pay_unit` | 급여 단위 | TEXT |  | 선택 | HOURLY(시급) / MONTHLY(월급) / PER_LESSON(회당). 같은 단위끼리만 비교합니다. |
| `pay_min` | 급여 하한 | BIGINT |  | 선택 |  |
| `pay_max` | 급여 상한 | BIGINT |  | 선택 |  |
| `term_type` | 근무 기간 종류 | TEXT |  | 선택 | LONG(장기) / SHORT(단기) / NEGOTIABLE(협의 가능). 협의 가능은 장기·단기 희망 강사 모두와 맞습니다. SHORT이면 end_on이 필수입니다. |
| `start_on` | 근무 시작일 | DATE |  | 선택 |  |
| `start_negotiable` | 시작일 협의 가능 여부 | BOOLEAN |  | 필수 (기본값 false) | 구인 작성의 "근무 시작 예정일 협의 가능" 체크입니다. |
| `end_on` | 근무 종료일 | DATE |  | 선택 |  |
| `closes_at` | 모집 마감 시각 | TIMESTAMPTZ |  | 선택 | 이 시각이 지나면 서버가 공고를 모집 중지(PAUSED)로 바꿉니다. 중요 조건이 아니어서 바꿔도 condition_version을 올리지 않습니다. |
| `min_career_months` | 최소 경력(개월) | INTEGER |  | 선택 |  |
| `extra_duties` | 수업 외 업무 | TEXT[] |  | 필수 | 여러 개를 선택할 수 있습니다. 선택 항목이 없을 때의 DB 기본값은 빈 배열(`'{}'`)입니다. |
| `duty_note` | 담당 수업·필수 조건 | TEXT |  | 선택 | 저장 전에 연락처·학원명 포함 여부를 검사합니다. |
| `extra_note` | 추가 안내 | TEXT |  | 선택 | 저장 전에 연락처·학원명 포함 여부를 검사합니다. |
| `adjustments` | 조건별 조정 범위 | JSONB |  | 필수 | 조건마다 REQUIRED(필수) 또는 NEGOTIABLE(협의 가능)을 저장합니다. 어긋난 조건은 한쪽이라도 협의 가능일 때만 추천합니다. |
| `condition_version` | 조건 버전 | INTEGER |  | 필수 | 추천 결과를 바꿀 수 있는 모든 입력(과목, 수강 대상, 근무 지역, 근무 시간, 급여, 기간·시작일, 수업 형태, 최소 경력, 수업 외 업무, 조건별 필수/협의)을 바꿀 때 1씩 올립니다. 안내 문구만 고치면 올리지 않습니다. |
| `condition_changed_at` | 중요 조건 변경 시각 | TIMESTAMPTZ |  | 선택 | condition_version을 올릴 때 함께 갱신합니다. NOT_MATCHED 종료 시각(거절 시각 또는 무응답 기한)보다 이 값이 늦으면 재추천 대기만 면제합니다. |
| `row_version` | 잠금 버전 | BIGINT |  | 필수 (기본값 0) | 같은 줄을 둘이 동시에 고칠 때 나중에 저장한 쪽이 앞선 저장을 모르고 덮어쓰지 않게 막는 값입니다(낙관적 잠금). 저장할 때마다 1씩 올리고, 읽었을 때의 값과 다르면 저장을 거절합니다. 이 테이블은 원장의 수정과 서버의 자동 모집 중지가 겹칠 수 있습니다.<br>업무에서 쓰는 버전(info_version, condition_version, verification_version 등)과는 다른 값이며 화면에 보여 주지 않습니다. |
| `created_at` | 접수 시각 | TIMESTAMPTZ |  | 필수 |  |
| `updated_at` | 변경 시각 | TIMESTAMPTZ |  | 필수 |  |

#### job_subject (구인 과목)

국어·영어·수학 등 과목 코드입니다. 음악·미술·체육과 기타(OTHER)를 포함하며 기타의 이름은 job_request.other_subject_name에 둡니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `subject_code` | 요청 과목 | TEXT | PK | 필수 |  |
| `job_request_id` | 구인 ID | UUID | PK<br>FK → `job_request.id` | 필수 | 한 공고가 찾는 과목 하나입니다. 공고 하나에 과목을 여러 개 둘 수 있습니다. |

#### job_grade (구인 수강 대상)

ELEM_LOW(초등 저학년 1~3) / ELEM_HIGH(초등 고학년 4~6) / M1 / M2 / M3 / H1 / H2 / H3 / ADULT(성인)

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `grade_code` | 수강 대상 | TEXT | PK | 필수 |  |
| `job_request_id` | 구인 ID | UUID | PK<br>FK → `job_request.id` | 필수 | 한 구인이 요청하는 학년 하나입니다. 같은 과목에서 요청 학년 모두를 가르칠 수 있는 강사를 찾습니다. |

#### job_slot (구인 근무 시간)

한 구인의 반복 요일별 근무 구간 한 개입니다. 요일별로 다른 시간을 설정할 수 있으며 근무 기간은 job_request.start_on/end_on에서 관리합니다. 특정 날짜 예외와 하루 단위 대타는 MVP에서 제외합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 근무 구간 ID | UUID | PK | 필수 |  |
| `job_request_id` | 구인 ID | UUID | FK → `job_request.id` | 필수 |  |
| `weekday` | 반복 요일 | SMALLINT |  | 필수 | 1=월요일, 7=일요일<br>제약: `CHECK (weekday BETWEEN 1 AND 7)` |
| `start_min` | 시작 시각(분) | SMALLINT |  | 필수 | 제약: `CHECK (0 <= start_min AND start_min < end_min AND end_min <= 1440)`<br>제약: `EXCLUDE USING gist (job_request_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&) — 같은 요일에 시간이 겹치는 구간을 막습니다. btree_gist 확장이 필요합니다.` |
| `end_min` | 종료 시각(분) | SMALLINT |  | 필수 | 제약: `CHECK (0 <= start_min AND start_min < end_min AND end_min <= 1440)`<br>제약: `EXCLUDE USING gist (job_request_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&) — 같은 요일에 시간이 겹치는 구간을 막습니다. btree_gist 확장이 필요합니다.` |

#### job_event (모집·조건 변경 이력)

공고의 모집 시작·중지·재개·종료, 게시판 공개 전환, 중요 조건 변경을 기록합니다. 조건이 바뀐 시각은 재추천 대기(14일)를 풀지 판단하는 기준이 됩니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 모집 이력 ID | UUID | PK | 필수 |  |
| `job_request_id` | 구인 ID | UUID | FK → `job_request.id` | 필수 |  |
| `actor_id` | 처리자 ID | UUID | FK → `account.id` | 선택 |  |
| `event_type` | 사건 종류 | TEXT |  | 필수 | OPENED(모집 시작) / PAUSED(모집 중지) / AUTO_PAUSED(모집 마감이 지나 서버가 모집 중지. 처리자 ID는 비움) / RESUMED(모집 재개) / CLOSED(모집 종료) / CONDITION_CHANGED(중요 조건 변경) / BOARD_ON(게시판 공개) / BOARD_OFF(게시판 비공개) |
| `condition_version` | 당시 조건 버전 | INTEGER |  | 필수 |  |
| `changes` | 변경 내용 | JSONB |  | 선택 | CONDITION_CHANGED일 때 익명 조건의 변경 전·후 값입니다. 상대에게는 해당 추천 회차 또는 면접 진행 이력에 남은 공개 가능한 값만 보여 줍니다. |
| `occurred_at` | 발생 시각 | TIMESTAMPTZ |  | 필수 |  |

#### region (지역 코드)

학원 소재지와 강사 통근 지역이 공유하는 행정구역입니다. 상위 지역을 선택한 강사를 하위 지역 구인과 비교합니다.

- 지역 코드는 행정안전부 법정동코드 10자리를 그대로 씁니다. 현재 쓰이는 코드만 넣고 폐지된 코드와 리 단위는 넣지 않습니다.
- 첫 버전은 구미 지역(경상북도, 구미시, 구미시의 읍·면·동 38곳)만 넣고 이후 전국으로 넓힙니다. 시 아래에 구가 있는 곳과 세종시를 세 단계에 맞추는 방법은 전국으로 넓힐 때 정합니다.
- 서버는 이 테이블을 읽기만 합니다. 값은 Flyway 스크립트로만 넣고 고칩니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 지역 코드 | TEXT | PK | 필수 | 법정동코드 10자리입니다(시·도 2자리 + 시·군·구 3자리 + 읍·면·동 3자리 + 리 2자리). 앞자리 0을 잃지 않도록 문자로 저장합니다. 리 단위를 넣지 않으므로 끝 두 자리는 00입니다. |
| `parent_id` | 상위 지역 코드 | TEXT | FK → `region.id` | 선택 | 시·도만 비웁니다. |
| `name` | 지역명 | TEXT |  | 필수 | 그 단계의 이름만 저장합니다. 예: 원평동 |
| `level` | 지역 단계 | TEXT |  | 필수 | SIDO(시·도) / SIGUNGU(시·군·구) / EUPMYEONDONG(읍·면·동) |

### 4-3. 강사 조건

강사 프로필과 희망 조건(지역, 가능 시간, 과목과 담당 대상), 제외할 학원을 담습니다.

```mermaid
erDiagram
    account ||--o| instructor_profile : "account_id"
    instructor_profile ||--o{ instructor_region : "instructor_id"
    region ||--o{ instructor_region : "region_id"
    instructor_profile ||--o{ instructor_slot : "instructor_id"
    instructor_profile ||--o{ instructor_subject_grade : "instructor_id"
    instructor_profile ||--o{ instructor_excluded_academy : "instructor_id"
    region ||--o{ instructor_excluded_academy : "region_id"
```

#### instructor_profile (강사 프로필)

강사의 구직 상태·경력·희망 조건입니다. 로그인 가능 여부와 신규 추천 수신 가능 여부를 따로 판단합니다. 시급·월급·회당 최소 희망액을 함께 저장하며 선택하지 않은 급여 단위는 NULL입니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `account_id` | 강사 회원 ID | UUID | PK<br>FK → `account.id` | 필수 |  |
| `search_status` | 구직 상태 | TEXT |  | 필수 | SEARCHING(구직 중. 조건에 맞는 새 추천을 받음) / PAUSED(쉬는 중. 새 추천을 받지 않음). 화면에서는 "구직 중"만 확인했습니다. |
| `career_months` | 총 경력(개월) | INTEGER |  | 선택 |  |
| `term_type` | 희망 기간 종류 | TEXT |  | 선택 | LONG(장기) / SHORT(단기) / NEGOTIABLE(협의 가능). 협의 가능은 장기·단기 공고 모두와 맞습니다. |
| `available_from` | 시작 가능일 | DATE |  | 선택 |  |
| `start_negotiable` | 시작일 협의 가능 여부 | BOOLEAN |  | 필수 (기본값 false) | 프로필의 "시작일 협의 가능" 체크입니다. |
| `available_until` | 종료 가능일 | DATE |  | 선택 | 희망 기간이 단기일 때 선택해서 입력합니다. |
| `work_types` | 희망 근무 형태 | TEXT[] |  | 필수 |  |
| `min_hourly_pay` | 최소 희망 시급 | BIGINT |  | 선택 |  |
| `min_monthly_pay` | 최소 희망 월급 | BIGINT |  | 선택 |  |
| `min_lesson_pay` | 최소 희망 회당 급여 | BIGINT |  | 선택 |  |
| `extra_duties` | 수업 외 업무 범위 | TEXT[] |  | 선택 | 맡을 수 있는 업무 코드 목록입니다. |
| `other_subject_name` | 기타 과목명 | TEXT |  | 선택 | 기타 과목은 한 개만 등록할 수 있으며 그 이름을 직접 입력합니다. 저장 전에 연락처·학원명 포함 여부를 검사합니다. |
| `intro` | 수업 소개 | TEXT |  | 선택 | 저장 전에 연락처·학원명 포함 여부를 검사합니다. |
| `schedule_note` | 일정 추가 안내 | TEXT |  | 선택 | 저장 전에 연락처·학원명 포함 여부를 검사합니다. |
| `adjustments` | 조건별 조정 범위 | JSONB |  | 필수 | 프로필의 조건별 협의 여부 다섯 항목(과목·학년, 희망 지역, 근무 일정, 급여, 수업 외 업무)을 REQUIRED(필수) 또는 NEGOTIABLE(협의 가능)로 저장합니다. |
| `condition_version` | 조건 버전 | INTEGER |  | 필수 | 추천 결과를 바꿀 수 있는 모든 입력(과목·담당 대상, 희망 지역, 가능 시간, 희망 급여, 기간·시작일, 수업 형태, 경력, 수업 외 업무, 조건별 필수/협의)을 바꿀 때 1씩 올립니다. 수업 소개만 고치면 올리지 않습니다. |
| `condition_changed_at` | 중요 조건 변경 시각 | TIMESTAMPTZ |  | 선택 | condition_version을 올릴 때 함께 갱신합니다. NOT_MATCHED 종료 시각(거절 시각 또는 무응답 기한)보다 이 값이 늦으면 재추천 대기만 면제합니다. |
| `completed_at` | 최초 완성 시각 | TIMESTAMPTZ |  | 선택 |  |
| `updated_at` | 변경 시각 | TIMESTAMPTZ |  | 필수 |  |

#### instructor_region (출근 가능 지역)

강사 한 명이 선택한 출근 가능 지역 하나입니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `instructor_id` | 강사 ID | UUID | PK<br>FK → `instructor_profile.account_id` | 필수 |  |
| `region_id` | 지역 코드 | TEXT | PK<br>FK → `region.id` | 필수 |  |

#### instructor_slot (강사 가능 시간)

강사의 반복 요일별 근무 가능 구간 한 개입니다. 저장된 행은 모두 가능한 시간이며 기간은 instructor_profile.available_from/available_until에서 관리합니다. 특정 날짜의 가능·불가 예외는 MVP에서 제외합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 가능 구간 ID | UUID | PK | 필수 |  |
| `instructor_id` | 강사 ID | UUID | FK → `instructor_profile.account_id` | 필수 |  |
| `weekday` | 반복 요일 | SMALLINT |  | 필수 | 1=월요일, 7=일요일<br>제약: `CHECK (weekday BETWEEN 1 AND 7)` |
| `start_min` | 시작 시각(분) | SMALLINT |  | 필수 | 제약: `CHECK (0 <= start_min AND start_min < end_min AND end_min <= 1440)`<br>제약: `EXCLUDE USING gist (instructor_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&) — 같은 요일에 시간이 겹치는 구간을 막습니다. btree_gist 확장이 필요합니다.` |
| `end_min` | 종료 시각(분) | SMALLINT |  | 필수 | 제약: `CHECK (0 <= start_min AND start_min < end_min AND end_min <= 1440)`<br>제약: `EXCLUDE USING gist (instructor_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&) — 같은 요일에 시간이 겹치는 구간을 막습니다. btree_gist 확장이 필요합니다.` |

#### instructor_subject_grade (강사 과목별 담당 대상)

과목과 담당 대상을 함께 저장합니다. 과목은 여러 개 둘 수 있고 기타(OTHER)는 한 개만 허용하며 이름은 instructor_profile.other_subject_name에 둡니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `subject_code` | 담당 과목 | TEXT | PK | 필수 |  |
| `grade_code` | 담당 대상 | TEXT | PK | 필수 | ELEM_LOW(초등 저학년 1~3) / ELEM_HIGH(초등 고학년 4~6) / M1 / M2 / M3 / H1 / H2 / H3 / ADULT(성인) |
| `instructor_id` | 강사 ID | UUID | PK<br>FK → `instructor_profile.account_id` | 필수 | 한 강사가 특정 과목에서 담당할 수 있는 학년 하나입니다. 과목과 학년의 잘못된 조합을 방지합니다. |

#### instructor_excluded_academy (제외할 학원)

강사가 자기 프로필을 보이고 싶지 않은 학원 한 곳입니다. 여러 곳을 등록할 수 있습니다. academy와 연결하지 않고 이름·지역·전화번호를 비교해 걸러 내며, 그 학원이 가입했는지는 어떤 형태로도 알려 주지 않습니다. [식별 기준] 이름과 지역(시·군·구)이 모두 같은 학원을 제외합니다. 이름이 같은 학원이 다른 지역에도 있을 수 있어(프랜차이즈) 이름만으로는 제외하지 않습니다. 전화번호를 입력했다면 학원의 담당자 연락처(academy.contact)와 같을 때도 제외합니다. [범위] 서버 자동 추천과 운영자 직접 추천에서 서로 제외합니다. 게시판·검색·공고 상세는 그대로 보여 주고 제외한 학원의 공고라는 표시도 하지 않습니다. [등록할 때] 그 학원과 진행 중인 매칭(응답 대기, 일정 조율, 일정 확정)을 끝내고 면접을 취소하며 정보 공개 동의를 종료합니다. 등록, 매칭 종료, 면접 취소, 동의 종료, 알림 생성을 같은 트랜잭션에서 처리합니다. 면접을 유지할지는 묻지 않고 등록 전에 안내만 합니다. 이미 면접을 진행한 매칭은 기록을 남기고 서로의 이름·연락처 열람만 막습니다. 채용 결과가 아직 없으면 원장이 기록할 수 있고, 채용 확인과 이의 처리 절차를 따릅니다. 학원이 나중에 이름·지역·연락처를 바꿔 제외 대상이 되어도 같은 처리를 합니다. [상대에게 보이는 것] 학원에는 제외 사실을 숨기고 거절·면접 취소와 같은 방식으로 즉시 안내합니다. 실제 사유는 운영자만 보는 progress_event에 남깁니다. [해제할 때] 일반 추천 규칙에 따라 다시 추천될 수 있습니다. 끝난 매칭과 취소된 면접은 되살리지 않습니다. 회원 간 차단(account_block)과는 역할이 다르며 따로 둡니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 제외 학원 ID | UUID | PK | 필수 |  |
| `instructor_id` | 강사 ID | UUID | FK → `instructor_profile.account_id` | 필수 | 제약: `UNIQUE (instructor_id, name_key, region_id)` |
| `academy_name` | 학원 이름 | TEXT |  | 필수 | 강사가 입력한 그대로 저장합니다. |
| `region_id` | 학원 지역 ID | TEXT | FK → `region.id` | 필수 | 제외할 학원이 있는 시·군·구입니다. 이름과 지역이 모두 같은 학원만 제외합니다.<br>제약: `UNIQUE (instructor_id, name_key, region_id)` |
| `phone` | 학원 전화번호 | TEXT |  | 선택 | 선택 입력입니다. 학원의 담당자 연락처와 비교하며 학원 대표 번호는 따로 받지 않습니다. |
| `name_key` | 비교용 학원 이름 | TEXT |  | 필수 | 공백·기호와 끝의 "학원"·"교습소"를 떼어 내 비교하기 쉽게 다듬은 이름입니다. 학원의 academy.name_key와 같고 지역(region_id)도 같으면 서로 추천하지 않습니다. 같은 강사가 같은 이름·지역을 두 번 등록할 수 없습니다.<br>제약: `UNIQUE (instructor_id, name_key, region_id)` |
| `phone_key` | 비교용 전화번호 | TEXT |  | 선택 | 숫자만 남긴 전화번호입니다. 학원의 담당자 연락처(academy.contact_key)와 같으면 이름·지역이 달라도 서로 추천하지 않습니다. |
| `created_at` | 등록 시각 | TIMESTAMPTZ |  | 필수 |  |

### 4-4. 매칭·추천 회차·결과

공고와 강사의 조합(매칭), 면접 의사를 물은 기록(추천 회차), 진행 이력을 담습니다.

```mermaid
erDiagram
    job_request ||--o{ match_case : "job_request_id"
    instructor_profile ||--o{ match_case : "instructor_id"
    account ||--o{ match_case : "owner_id"
    account |o--o{ match_case : "created_by"
    account |o--o{ match_case : "result_reported_by"
    match_case ||--o{ match_round : "case_id"
    match_case |o--o{ progress_event : "case_id"
    job_request |o--o{ progress_event : "job_request_id"
    account |o--o{ progress_event : "actor_id"
```

#### match_case (매칭)

구인 한 건과 강사 한 명의 조합입니다. 같은 조합은 한 줄만 두며 다시 추천되어도 같은 매칭 번호를 씁니다. 양쪽 면접 의사는 match_round에 회차별로 저장하고 여기에는 현재 진행 상태와 채용 결과를 둡니다. [채용 확인] 원장이 채용을 기록하면 강사에게 확인을 요청합니다. 강사가 맞다고 답하거나 확인 기한(서버 설정값, 기본 2일)까지 답이 없으면 채용으로 확정합니다. 기한 내 이의가 접수되면 양측 동의를 종료하고 원장에게 알립니다. 자동 확정을 중단하고 운영자가 양측에 직접 확인한 뒤 채용 또는 미채용으로 확정합니다. 모집을 종료할지는 원장이 채용을 기록할 때 바로 묻습니다. [잠금] 매칭의 상태를 바꾸는 처리는 이 줄을 잠근 뒤(비관적 잠금) 추천 회차·면접·면접 후보 일정·정보 공개 동의를 함께 고칩니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 매칭 ID | UUID | PK | 필수 |  |
| `job_request_id` | 구인 ID | UUID | FK → `job_request.id` | 필수 | 제약: `UNIQUE (job_request_id, instructor_id)` |
| `instructor_id` | 강사 ID | UUID | FK → `instructor_profile.account_id` | 필수 | 제약: `UNIQUE (job_request_id, instructor_id)` |
| `owner_id` | 담당 원장 ID | UUID | FK → `account.id` | 필수 |  |
| `match_no` | 매칭 번호 | INTEGER |  | 필수 | 6자리 난수 하나를 양쪽이 함께 씁니다. 강사 화면에는 AC-482131(학원), 원장 화면에는 TC-482131(강사), 운영자 화면에는 매칭 482131로 표시합니다. 사람 단위 번호가 아니어서 다른 매칭과 연결되지 않습니다.<br>제약: `UNIQUE (match_no)`<br>제약: `CHECK (match_no BETWEEN 100000 AND 999999)` |
| `source` | 추천 출처 | TEXT |  | 필수 | SERVER(서버 자동 추천) / OPERATOR(운영자 직접 추천) |
| `created_by` | 직접 추천한 운영자 | UUID | FK → `account.id` | 선택 | 최근 추천이 운영자 직접 추천일 때만 채웁니다. 이전 전송자는 회차별 진행 이력으로 보존합니다. |
| `state` | 매칭 상태 | TEXT |  | 필수 | RESPONDING(면접 의사 확인 중) / INTERVIEWING(일정 조율부터 최종 결과 확정 전까지. 강사 확인 대기와 운영자 확인 중을 포함) / CLOSED(종료)<br>다시 추천되면 CLOSED에서 RESPONDING으로 돌아가며 close_reason과 closed_at을 비웁니다. |
| `created_at` | 첫 추천 시각 | TIMESTAMPTZ |  | 필수 |  |
| `close_reason` | 종료 사유 | TEXT |  | 선택 | NOT_MATCHED(거절 즉시 또는 무응답 기한에 종료) / CONDITION_CHANGED(조건이 바뀌어 더는 맞지 않음. 면접 단계에서는 바꾼 항목이 양쪽 모두 필수이고 서로 맞지 않을 때) / INTERVIEW_CANCELLED(면접 전 한쪽이 직접 취소) / INTERVIEW_NOT_HELD(면접 미진행) / HIRED(채용) / NOT_HIRED(미채용) / RESTRICTED(차단·제재·탈퇴)<br>누가 거절했는지는 match_round에만 남고 상대에게 보여 주지 않습니다.<br>INTERVIEW_CANCELLED와 INTERVIEW_NOT_HELD는 종료 뒤에 중요 조건이 바뀐 경우에만 다시 추천합니다. HIRED와 NOT_HIRED는 다시 추천하지 않습니다.<br>강사가 학원을 제외해 끝난 매칭도 상대가 구분할 수 없게 NOT_MATCHED(응답 대기 중이던 경우) 또는 INTERVIEW_CANCELLED(면접이 잡혀 있던 경우)를 씁니다. 실제 사유는 운영자만 보는 progress_event에 남깁니다.<br>제약: `CHECK ((state = 'CLOSED') = (close_reason IS NOT NULL))` |
| `closed_at` | 매칭 종료 시각 | TIMESTAMPTZ |  | 선택 | NOT_MATCHED는 거절 시각 또는 무응답 기한을 기록합니다. 지연된 작업의 실행 시각으로 대기를 연장하지 않습니다.<br>제약: `CHECK ((state = 'CLOSED') = (closed_at IS NOT NULL))` |
| `hiring_outcome` | 채용 결과 | TEXT |  | 선택 | HIRED(채용 보고 또는 확정) / NOT_HIRED(미채용 확정) / UNDECIDED(원장 결정 전) / UNDER_REVIEW(강사 이의 또는 정지·탈퇴에 따른 응답 불가로 운영자 확인 중). 면접 진행 후에만 기록합니다. HIRED는 hiring_confirmed_at이 있어야 확정입니다. |
| `result_reported_by` | 결과 보고자 | UUID | FK → `account.id` | 선택 |  |
| `result_reported_at` | 결과 보고 시각 | TIMESTAMPTZ |  | 선택 |  |
| `hiring_confirm_due_at` | 채용 확인 기한 | TIMESTAMPTZ |  | 선택 | 채용 보고 후 강사 응답 기한(기본 2일)입니다. 기한에 이의·확정·종료 기록이 없는 HIRED만 자동 확정합니다. |
| `hiring_confirmed_at` | 채용 확정 시각 | TIMESTAMPTZ |  | 선택 | 강사 동의, 기한 내 무응답 또는 운영자의 최종 채용 결정 시에만 기록합니다. |
| `hiring_disputed_at` | 강사 이의 시각 | TIMESTAMPTZ |  | 선택 | 강사가 기한 내 채용을 부인한 시각입니다. 즉시 UNDER_REVIEW로 전환하고 양측 동의를 종료합니다. 처리 뒤에도 보존합니다. |
| `hiring_dispute_reviewed_at` | 이의 확인 시각 | TIMESTAMPTZ |  | 선택 | 운영자가 양측에 확인한 뒤 최종 결과를 저장한 시각입니다. 목록 조회로는 채우지 않습니다. 이의 시각이 있고 이 값이 없는 UNDER_REVIEW 건만 확인 목록에 남습니다. |
| `updated_at` | 변경 시각 | TIMESTAMPTZ |  | 필수 |  |

#### match_round (추천 회차)

한 매칭 안에서 양쪽에 면접 의사를 한 번 물은 기록입니다. 첫 추천, 조건 변경 뒤 다시 묻기, 대기 뒤 재추천이 각각 한 줄입니다. 한 매칭에서 열린 회차는 하나뿐입니다. 조건 변경 뒤 다시 묻기는 조건 저장, 기존 회차 종료, 새 회차 생성, 알림 생성을 같은 트랜잭션에서 처리합니다. 이메일 발송만 커밋 뒤에 합니다. 강사가 학원을 제외해 끝나는 회차는 강사의 거절(DECLINE)과 같은 값으로 기록합니다. 일반 거절과 동일하게 즉시 종료하고 자리를 비웁니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 추천 회차 ID | UUID | PK | 필수 | `UNIQUE (case_id, id)`로 신고한 회차와 매칭을 함께 검사합니다. |
| `case_id` | 매칭 ID | UUID | FK → `match_case.id` | 필수 | 제약: `UNIQUE (case_id, round_no)`<br>제약: `UNIQUE (case_id) WHERE closed_at IS NULL` |
| `round_no` | 회차 번호 | INTEGER |  | 필수 | 1부터 시작합니다.<br>제약: `UNIQUE (case_id, round_no)`<br>제약: `CHECK (round_no >= 1)` |
| `kind` | 회차 종류 | TEXT |  | 필수 | RECOMMEND(첫 추천 또는 대기 뒤 재추천) / RECONFIRM(조건 변경 뒤 다시 묻기)<br>면접이 잡힌 뒤의 조건 변경은 회차를 만들지 않습니다. 바꾼 항목이 양쪽 모두 필수이고 서로 맞지 않으면 면접을 취소하고, 그렇지 않으면 면접을 유지하고 상대에게 변경 전·후를 알립니다. |
| `changed_side` | 조건을 바꾼 쪽 | TEXT |  | 선택 | OWNER(원장) / INSTRUCTOR(강사). RECONFIRM에서만 채웁니다. 바꾼 쪽의 WANT는 이전 회차에서 그대로 옮겨 오고 상대에게만 다시 묻습니다.<br>열린 최신 회차만 대체합니다. 거절로 종료된 조합은 재추천 규칙을 따릅니다.<br>제약: `CHECK ((kind = 'RECONFIRM') = (changed_side IS NOT NULL))` |
| `sent_at` | 보낸 시각 | TIMESTAMPTZ |  | 필수 | 양쪽에 같은 시각에 보냅니다. |
| `expires_at` | 응답 기한 | TIMESTAMPTZ |  | 필수 | 양쪽 기한이 같습니다. 기간(첫 추천, 조건 변경 뒤)은 서버 설정값이며 공고의 모집 마감 시각을 넘지 않습니다. |
| `owner_intent` | 원장 응답 | TEXT |  | 선택 | WANT(면접 희망) / DECLINE(거절). NULL은 아직 응답하지 않음입니다. |
| `owner_intent_at` | 원장 응답 시각 | TIMESTAMPTZ |  | 선택 |  |
| `instructor_intent` | 강사 응답 | TEXT |  | 선택 | WANT(면접 희망) / DECLINE(거절). NULL은 아직 응답하지 않음입니다. |
| `instructor_intent_at` | 강사 응답 시각 | TIMESTAMPTZ |  | 선택 |  |
| `job_version` | 보낼 때 구인 조건 버전 | INTEGER |  | 필수 |  |
| `instructor_version` | 보낼 때 강사 조건 버전 | INTEGER |  | 필수 |  |
| `snapshot` | 익명 조건 사본 | JSONB |  | 필수 | 보낼 때의 양쪽 조건과 어긋난 항목, 각자의 필수·협의 가능 설정입니다. 학원명·연락처·상세 주소·강사 이름은 넣지 않습니다. 이전 회차 사본과 비교해 변경 전·후를 보여 줍니다. 파기 후에는 `{"erased":true}`만 남깁니다. |
| `match_grade` | 추천 표시 | TEXT |  | 필수 | EXACT(조건 일치) / PAY_NEAR(급여 근접) / CHECK_NEEDED(확인 필요) |
| `outcome` | 회차 결과 | TEXT |  | 선택 | MATCHED(양쪽 희망) / NOT_MATCHED(한쪽 거절 또는 기한 내 무응답) / CONDITION_ENDED(조건 변경으로 종료. 거절이 아니므로 재추천 대기를 두지 않음) / REPLACED(새 회차로 대체)<br>거절 즉시 또는 무응답 기한에 NOT_MATCHED로 회차와 매칭을 종료하고 자리를 비웁니다. 같은 조합은 종료 시각부터 기본 14일 대기하며, 이후 중요 조건이 바뀌면 즉시 자격을 재검사할 수 있습니다.<br>제약: `CHECK ((outcome IS NULL) = (closed_at IS NULL))` |
| `closed_at` | 회차 종료 시각 | TIMESTAMPTZ |  | 선택 | NOT_MATCHED는 매칭과 같은 거절 시각 또는 무응답 기한입니다.<br>제약: `UNIQUE (case_id) WHERE closed_at IS NULL` |
| `archived_at` | 이전 매칭의 종료 시각 | TIMESTAMPTZ |  | 선택 | 같은 두 사람이 재추천되기 직전에 원래 매칭의 종료 시각을 고정합니다. 현재 묶음은 `match_case.closed_at`을 사용합니다. |

#### progress_event (상담·진행 이력)

매칭 또는 공고에서 일어난 일과 운영자의 안내·메모를 시간순으로 남깁니다. 매칭 이력이면 case_id, 아직 매칭이 없는 공고(추천할 강사를 찾는 중)의 이력이면 job_request_id를 채웁니다. 현재 상태를 바꾸는 트랜잭션에 이력을 함께 추가합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 진행 이력 ID | UUID | PK | 필수 |  |
| `case_id` | 매칭 ID | UUID | FK → `match_case.id` | 선택 | 제약: `CHECK (num_nonnulls(case_id, job_request_id) = 1)` |
| `job_request_id` | 구인 ID | UUID | FK → `job_request.id` | 선택 | 매칭 없이 공고에만 남기는 이력일 때 채웁니다.<br>제약: `CHECK (num_nonnulls(case_id, job_request_id) = 1)` |
| `actor_id` | 기록자 ID | UUID | FK → `account.id` | 선택 |  |
| `event_type` | 사건 종류 | TEXT |  | 필수 | 화면에서 확인한 값: RECOMMENDED(익명 추천 도착) / OPERATOR_RECOMMENDED(직접 추천 회차와 요청 번호, OPERATOR_ONLY) / INTENT_RECORDED(첫 희망, 운영자 전용) / MATCHED(면접 조율 시작) / SLOTS_PROPOSED(후보 제시) / SLOTS_EXPIRED(후보 전체 만료 안내) / SLOT_SELECTED(강사 선택) / OTHER_SLOTS_REQUESTED(다른 후보 요청) / INTERVIEW_CONFIRMED(일정 확정) / INTERVIEW_RESCHEDULED(재조율) / INTERVIEW_CANCELLED(직접 취소) / INTERVIEW_PLACE_CHANGED(장소 변경) / MATCH_ENDED(일반 종료) / RECONFIRM_REQUEST(재응답 요청) / CONDITION_ENDED(조건 불일치 종료) / CONDITION_CHANGE_NOTICE(면접 유지) / INTERVIEW_CONDITION_CANCELLED(조건 충돌로 면접 취소) / CONDITION_VIEWED(추천 조건 확인) / REPORTED(신고 접수) / OPERATOR_NOTICE(운영 안내 전송) / INTERNAL_MEMO(내부 메모). 2026-12-17에 추가한 값: EXCLUDED_AUTO_CLOSED(강사의 학원 제외로 매칭 자동 종료. 열람 범위는 항상 OPERATOR_ONLY) / INTERVIEW_ATTENDANCE(회차별 진행 여부) / HIRING_REPORTED(결과 보고·변경) / RESULT_RECORD_REQUEST(결정 전 안내) / HIRING_CONFIRMED(강사 확인) / HIRING_AUTO_CONFIRMED(기한 무응답) / HIRING_DISPUTED(채용 이의 접수) / HIRING_DISPUTE_RESOLVED(운영자 최종 결정. OPERATOR_ONLY로 담당자, 시각, 근거와 결과 기록). 나머지는 구현하면서 추가합니다. |
| `visibility` | 열람 범위 | TEXT |  | 필수 | PARTIES(당사자에게 보임) / OPERATOR_ONLY(운영자만) |
| `occurred_at` | 발생 시각 | TIMESTAMPTZ |  | 필수 |  |
| `details` | 사건별 내용 | JSONB |  | 필수 | 운영 안내·메모는 `requestId`, `message`, `recipients`를 저장한다. 메모의 수신자는 빈 배열이다. |

### 4-5. 면접·정보 공개

면접 일정과 후보 시간, 정보 공개 동의를 담습니다.

```mermaid
erDiagram
    match_case ||--o| interview : "case_id"
    interview_slot |o--o| interview : "selected_slot_id"
    account |o--o{ interview : "held_recorded_by"
    interview ||--o{ interview_slot : "case_id"
    account ||--o{ interview_slot : "proposed_by"
    match_case ||--o{ disclosure_consent : "case_id"
    interview_slot ||--o{ disclosure_consent : "slot_id"
```

#### interview (첫 면접)

6-5에서 `case_id`, `state`, `schedule_version`을 만들고 [7-1 마이그레이션](../src/main/resources/db/migration/matching/V20261221222300__create_interview_slots.sql)에서 `venue`와 `interview_slot`을 추가합니다. 7-2에서는 강사 선택과 확인 시각을 함께 기록하고 아래 복합 외래 키로 후보의 매칭·회차를 검사합니다. [7-3 마이그레이션](../src/main/resources/db/migration/matching/V20261221234800__confirm_interview.sql)부터 확정 상태는 강사의 선택과 양측 확인 시각이 있어야 합니다. 재조율해도 최초 확정 시각은 보존합니다.

한 매칭의 첫 면접 한 건입니다. 양쪽이 모두 면접을 희망한 시점(match_round.outcome = MATCHED)에 일정 조율 중(SCHEDULING) 상태로 만듭니다. 7-4에서 재조율하면 회차를 올리고 장소·선택·현재 확인 시각을 초기화합니다. 직접 취소는 면접을 `CANCELLED`, 매칭을 `CLOSED / INTERVIEW_CANCELLED`로 끝내고 추천 회차의 성사 기록과 지난 후보는 보존합니다. match_case가 다시 추천되어 이 줄을 다시 쓰면 schedule_version을 올리고 선택한 후보·확인 시각·진행 기록을 비웁니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `case_id` | 매칭 ID | UUID | PK<br>FK → `match_case.id` | 필수 |  |
| `state` | 면접 상태 | TEXT |  | 필수 | SCHEDULING(일정 조율 중) / CONFIRMED(일정 확정) / CANCELLED(면접 전 한쪽이 직접 취소했거나 조건 변경으로 자동 취소. 강사가 학원을 제외해 취소된 면접도 이 값) / CLOSED(진행 여부 기록 뒤 종료) |
| `schedule_version` | 일정 회차 | INTEGER |  | 필수 |  |
| `selected_slot_id` | 선택한 후보 ID | UUID | FK → `interview_slot.id` | 선택 | 강사 확인 시각과 함께 저장합니다. 확정 전 시작한 후보는 다시 선택하지 못합니다. |
| `owner_confirmed_at` | 원장 확정 시각 | TIMESTAMPTZ |  | 선택 |  |
| `instructor_confirmed_at` | 강사 확정 시각 | TIMESTAMPTZ |  | 선택 |  |
| `first_confirmed_at` | 최초 확정 시각 | TIMESTAMPTZ |  | 선택 |  |
| `venue` | 면접 장소 | TEXT |  | 선택 | 원장이 정하는 면접 장소입니다. 비워 두면 공고를 등록한 학원의 주소(academy.address)를 씁니다. 카페나 화상 면접처럼 다른 장소를 적을 수 있습니다.<br>강사에게는 양쪽이 공개에 동의한 뒤에만 보여 줍니다. 면접 시간 전까지 원장이 바꿀 수 있고, 동의 뒤에 바꾸면 강사에게 알림만 보내며 동의를 다시 받지 않습니다. |
| `held_status` | 면접 진행 여부 | TEXT |  | 선택 | HELD(진행함. 전화·화상 면접 포함) / NOT_HELD(진행하지 않음). 예정 종료 시각부터 원장 또는 운영자가 기록합니다. 재조율 시 이전 결과는 운영자 전용 INTERVIEW_ATTENDANCE 이력으로 보존하고 새 회차의 값은 비웁니다. |
| `not_held_reason` | 미진행 사유 | TEXT |  | 선택 | CANCELLED(일정 취소) / NO_SHOW(상대가 참석하지 않음) / OTHER(기타). 진행하지 않음일 때 필수이며 이후 일정을 다시 잡거나 매칭을 종료합니다. |
| `held_recorded_at` | 진행 여부 기록 시각 | TIMESTAMPTZ |  | 선택 |  |
| `held_recorded_by` | 진행 여부 기록자 | UUID | FK → `account.id` | 선택 | 원장 또는 대신 기록한 운영자입니다. |

#### interview_slot (면접 후보 일정)

한 면접의 한 회차에서 원장이 제시한 후보 3개입니다. [면접 API](interview-api.md)는 시작 전인 후보만 유효하다고 표시합니다. 현재 회차의 후보가 모두 만료되고 새로 제시할 때 회차를 올립니다. 재추천이 성사되면 지난 장소를 비우고 새 회차로 시작합니다.

후보 제시 이력은 `SLOTS_PROPOSED`, 전체 만료 이력은 `SLOTS_EXPIRED`입니다. `progress_event.details`에는 일정 회차 번호만 담습니다. 만료 이력에는 매칭과 회차별 고유 인덱스를 두며 알림과 함께 저장합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 후보 일정 ID | UUID | PK | 필수 | 제약: `UNIQUE (case_id, schedule_version, id)`<br>제약: `UNIQUE (case_id, id)` |
| `case_id` | 면접의 매칭 ID | UUID | FK → `interview.case_id` | 필수 | 제약: `UNIQUE (case_id, schedule_version, id)`<br>제약: `UNIQUE (case_id, id)` |
| `schedule_version` | 일정 회차 | INTEGER |  | 필수 | 제약: `UNIQUE (case_id, schedule_version, id)` |
| `start_at` | 시작 시각 | TIMESTAMPTZ |  | 필수 | 미래의 정각 또는 30분. 이 시각부터 선택할 수 없습니다. |
| `end_at` | 종료 시각 | TIMESTAMPTZ |  | 필수 | 정각 또는 30분이며 시작보다 최소 30분 늦습니다. 같은 면접과 회차에서 구간 중복을 금지합니다. |
| `proposed_by` | 제시자 ID | UUID | FK → `account.id` | 필수 |  |
| `created_at` | 제시 시각 | TIMESTAMPTZ |  | 필수 |  |

#### disclosure_consent (정보 공개 동의)

[7-5 마이그레이션](../src/main/resources/db/migration/matching/V20261221235800__create_disclosure_consent.sql)에서 매칭·후보 복합 외래 키와 매칭·당사자별 활성 동의 한 건 제약을 적용합니다. [동의 API](interview-api.md)의 `revision`은 해당 측의 종료 동의 수, `venueVersion`은 이 매칭의 장소 변경 이력 수입니다. 미리보기 검사에 쓰며 개인정보와 별도 버전 칸을 추가하지 않습니다.

한 당사자가 특정 상대·일정·정보 버전에 대해 직접 동의한 기록입니다. 원장과 강사의 동의를 각각 저장합니다. 별도 열람 권한 테이블 없이 현재 양측 동의·일정·정보 버전과 이용 상태로 열람 가능 여부를 판단합니다. 면접 장소(interview.venue)를 바꾸는 것은 동의를 종료하지 않습니다. 채용 이의 접수 시 양측의 유효한 동의를 종료하며, 운영자 결정 뒤에도 복구하지 않습니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 공개 동의 ID | UUID | PK | 필수 |  |
| `case_id` | 매칭 ID | UUID | FK → `match_case.id` | 필수 |  |
| `side` | 동의자 측 | TEXT |  | 필수 | OWNER(원장) / INSTRUCTOR(강사) |
| `slot_id` | 동의한 일정 ID | UUID | 복합 FK | 필수 | `(case_id, slot_id)` → `interview_slot(case_id, id)` |
| `fields` | 공개 허용 항목 | TEXT[] |  | 필수 | 동의할 때 화면에 보여 준 공개 항목 목록입니다. 첫 버전은 묶음 동의라 원장은 학원명·학원 연락처·면접 장소, 강사는 이름·연락처로 고정이며 항목을 고르는 기능은 없습니다. |
| `notice_version` | 안내문 버전 | TEXT |  | 필수 | 당사자가 확인한 버전을 보존합니다. [v2 전환 마이그레이션](../src/main/resources/db/migration/matching/V20261231134000__end_v1_disclosure_consents.sql)은 종료되지 않은 v1만 종료하고, 새로 동의하면 v2 행을 추가합니다. |
| `account_info_version` | 계정 정보 버전 | INTEGER |  | 필수 |  |
| `academy_info_version` | 학원 정보 버전 | INTEGER |  | 선택 |  |
| `agreed_at` | 동의 시각 | TIMESTAMPTZ |  | 필수 |  |
| `ended_at` | 동의 종료 시각 | TIMESTAMPTZ |  | 선택 |  |
| `end_reason` | 종료 사유 | TEXT |  | 선택 | MATCH_CLOSED(미채용·면접 취소·면접 미진행 종료) / HIRING_DISPUTED(채용 이의 접수) / BLOCKED(차단) / ACADEMY_EXCLUDED(강사가 학원을 제외함. 상대 화면에는 사유를 구분해 보여 주지 않음) / SUSPENDED(정지) / ACCOUNT_WITHDRAWN(탈퇴) / INFO_CHANGED(정보 변경) / REVERIFICATION(학원 재검수) / SCHEDULE_CHANGED(일정 변경) / NOTICE_CHANGED(안내문 변경) / WITHDRAWN(철회. 첫 버전에서는 철회 기능이 없어 쓰지 않음)<br>종료된 동의는 되살리지 않습니다. 다시 공개하려면 새로 동의합니다.<br>제약: `CHECK ((ended_at IS NULL) = (end_reason IS NULL))` |

### 4-6. 보호·알림

차단, 제재, 신고, 감사 기록, 알림과 알림 발송을 담습니다.

```mermaid
erDiagram
    account ||--o{ account_block : "blocker_id"
    account ||--o{ account_block : "blocked_id"
    account ||--o{ account_sanction : "account_id"
    account ||--o{ account_sanction : "decided_by"
    account |o--o{ account_sanction : "revoked_by"
    abuse_report |o--o| account_sanction : "report_id"
    account ||--o{ abuse_report : "reporter_id"
    account |o--o{ abuse_report : "target_account_id"
    academy |o--o{ abuse_report : "target_academy_id"
    job_request |o--o{ abuse_report : "target_job_id"
    match_case ||--o{ abuse_report : "target_case_id"
    match_round ||--o{ abuse_report : "target_case_id, target_round_id"
    account |o--o{ abuse_report : "handled_by"
    account |o--o{ audit_event : "actor_id"
    account ||--o{ notification : "recipient_id"
    match_case |o--o{ notification : "case_id"
    job_request |o--o{ notification : "job_request_id"
    verification_case |o--o{ notification : "verification_id"
    abuse_report |o--o{ notification : "report_id"
    notification ||--o{ notification_delivery : "notification_id"
```

#### account_block (회원 간 차단)

차단한 사람과 상대 및 차단 기간입니다. 한쪽의 활성 차단만 있어도 두 계정 사이의 모든 학원·공고에 적용합니다. [회원 보호 API](safety-api.md)의 차단·정지·탈퇴는 대기 추천과 시작 전 면접을 `RESTRICTED`로 종료하고, 양측 공개 동의를 종료합니다. 이미 시작한 면접과 확정한 채용은 보존합니다. 해제해도 예전 공개 동의는 복구하지 않습니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 차단 ID | UUID | PK | 필수 |  |
| `blocker_id` | 차단자 ID | UUID | FK → `account.id` | 필수 |  |
| `blocked_id` | 차단 대상 ID | UUID | FK → `account.id` | 필수 |  |
| `started_at` | 시작 시각 | TIMESTAMPTZ |  | 필수 |  |
| `ended_at` | 해제 시각 | TIMESTAMPTZ |  | 선택 |  |

#### account_sanction (회원 제재)

한 회원에 적용한 경고·정지의 사유와 기간입니다. 신고에 따른 이용 정지를 조기 해제하면 해제 시각, 담당자, 근거를 함께 기록합니다. 조기 해제 기록과 현재 유효 여부를 확인합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 제재 ID | UUID | PK | 필수 |  |
| `account_id` | 대상 회원 ID | UUID | FK → `account.id` | 필수 |  |
| `decided_by` | 결정자 ID | UUID | FK → `account.id` | 필수 |  |
| `report_id` | 관련 신고 ID | UUID | FK → `abuse_report.id` | 선택 |  |
| `kind` | 제재 종류 | TEXT |  | 필수 | WARNING(경고) / SUSPENSION(정지) |
| `reason` | 제재 사유 | TEXT |  | 필수 |  |
| `starts_at` | 시작 시각 | TIMESTAMPTZ |  | 필수 | 제재를 적용한 시각입니다. 제재는 저장하는 즉시 시작하며 미래 시각을 넣지 않습니다. |
| `ends_at` | 예정 종료 시각 | TIMESTAMPTZ |  | 선택 |  |
| `revoked_at` | 조기 해제 시각 | TIMESTAMPTZ |  | 선택 |  |
| `revoked_by` | 해제 담당자 | UUID | FK → `account.id` | 선택 | 조기 해제 시 기록 |
| `revoke_reason` | 해제 근거 | TEXT |  | 선택 | 운영자만 열람 |

#### abuse_report (신고)

신고 한 건과 처리 결과를 기록합니다. 신고 처리와 계정 제재는 별도로 추적합니다. 현재 신고 한 건당 제재는 최대 한 건입니다. 대상(회원·학원·구인) 가운데 하나만 채우고, 신고를 시작한 매칭과 해당 회차를 함께 기록합니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 신고 ID | UUID | PK | 필수 |  |
| `request_id` | 재시도 식별자 | UUID | 회원과 함께 고유 | 필수 | 같은 입력의 중복 접수를 방지합니다. |
| `target_round_id` | 신고 회차 | UUID | FK → `match_round.id` | 필수 | `target_case_id`와 함께 참조하므로 다른 매칭의 회차로 신고할 수 없습니다. |
| `reporter_id` | 신고자 ID | UUID | FK → `account.id` | 필수 |  |
| `report_no` | 신고 번호 | TEXT |  | 필수 | 연도와 그해 순번을 이은 값입니다(예: 2026-0101). 화면에는 RPT-를 붙여 RPT-2026-0101로 표시합니다.<br>제약: `UNIQUE (report_no)` |
| `category` | 신고 대상 구분 | TEXT |  | 필수 | JOB_CONTENT(공고 내용) / PROFILE_CONTENT(프로필 내용) / OTHER(기타) |
| `report_type` | 신고 유형 | TEXT |  | 필수 | [신고 유형 7개](safety-api.md) 중 하나입니다. |
| `target_account_id` | 대상 회원 ID | UUID | FK → `account.id` | 선택 | 제약: `CHECK (num_nonnulls(target_account_id, target_academy_id, target_job_id) = 1)` |
| `target_academy_id` | 대상 학원 ID | UUID | FK → `academy.id` | 선택 |  |
| `target_job_id` | 대상 구인 ID | UUID | FK → `job_request.id` | 선택 |  |
| `target_case_id` | 대상 매칭 ID | UUID | FK → `match_case.id` | 필수 | 매칭에서만 접수합니다. 대상 하나와 함께 저장합니다. |
| `status` | 처리 상태 | TEXT |  | 필수 | NEW(신규 접수·미조치) / REVIEWING(검토 중) / RESOLVED(처리 완료) |
| `reason` | 신고 사유 | TEXT |  | 필수 |  |
| `reported_snapshot` | 신고 당시 표시 내용 | JSONB |  | 필수 | 보관 중인 익명 조건만 복사합니다. 없으면 회차 번호와 파기 표시만 기록하며 신고 종결 후 30일에 원문을 지웁니다. |
| `handled_by` | 처리 담당자 | UUID | FK → `account.id` | 선택 |  |
| `action_level` | 조치 수준 | TEXT |  | 선택 | [처리 결정 6종](safety-api.md) 중 선택합니다. 경고·정지처럼 계정에 적용하는 제재는 account_sanction에 따로 기록합니다. |
| `resolution` | 처리 근거 | TEXT |  | 선택 | 운영자가 판단한 근거입니다. |
| `reporter_reply` | 신고자에게 전달할 결과 | TEXT |  | 선택 | 신고자에게 보여 주는 처리 결과 문구입니다. |
| `internal_note` | 내부 기록 | TEXT |  | 선택 | 운영자만 보는 기록입니다. |
| `row_version` | 잠금 버전 | BIGINT |  | 필수 (기본값 0) | 같은 줄을 둘이 동시에 고칠 때 나중에 저장한 쪽이 앞선 저장을 모르고 덮어쓰지 않게 막는 값입니다(낙관적 잠금). 저장할 때마다 1씩 올리고, 읽었을 때의 값과 다르면 저장을 거절합니다. 이 테이블은 운영자 여러 명이 함께 처리합니다.<br>업무에서 쓰는 버전(info_version, condition_version, verification_version 등)과는 다른 값이며 화면에 보여 주지 않습니다. |
| `created_at` | 접수 시각 | TIMESTAMPTZ |  | 필수 |  |
| `resolved_at` | 처리 완료 시각 | TIMESTAMPTZ |  | 선택 |  |
| `erased_at` | 신고 원문 파기 시각 | TIMESTAMPTZ |  | 선택 | 종결한 건의 사본, 사유, 답변과 메모를 지운 시각입니다. |

#### report_number_counter (신고 번호 순번)

신고 기록이 삭제되어도 이미 발급한 번호를 재사용하지 않도록 연도마다 한 줄만 관리합니다. 번호 발급과 신고 접수는 한 트랜잭션입니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `report_year` | 접수 연도 | INTEGER | PK | 필수 | 기존 신고 번호의 연도를 따릅니다. |
| `last_number` | 마지막 발급 순번 | BIGINT | | 필수 | 양수만 허용합니다. 기존 자료의 연도별 최댓값으로 시작합니다. |

#### audit_event (접근·운영 감사)

민감정보 열람과 운영 조치를 누가 어떤 목적으로 수행했는지 보존합니다. 삭제된 대상도 조사할 수 있도록 대상 식별자를 남깁니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 감사 ID | UUID | PK | 필수 |  |
| `actor_id` | 행위자 ID | UUID | FK → `account.id` | 선택 |  |
| `target_type` | 대상 유형 | TEXT |  | 필수 |  |
| `target_id` | 대상 ID | UUID |  | 필수 |  |
| `action` | 행위 종류 | TEXT |  | 필수 | 면접·채용은 VIEW_PRIVATE, RECORD_ATTENDANCE, REPORT_HIRING, CONFIRM_HIRING, DISPUTE_HIRING, RESOLVE_HIRING 등을 기록합니다. |
| `purpose` | 처리 목적 | TEXT |  | 필수 |  |
| `result` | 처리 결과 | TEXT |  | 필수 |  |
| `occurred_at` | 발생 시각 | TIMESTAMPTZ |  | 필수 |  |

#### notification (알림)

사건·수신자별 서비스 알림과 읽음 상태입니다. 서비스 안 알림은 항상 만들고 이메일은 회원의 알림 설정을 따릅니다. 이메일 같은 외부 채널로 보낸 상태는 notification_delivery에 채널별로 둡니다. 알림 문구와 이메일에는 상대의 이름·학원명·연락처·주소를 넣지 않고 익명 번호만 씁니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 알림 ID | UUID | PK | 필수 |  |
| `recipient_id` | 수신자 ID | UUID | FK → `account.id` | 필수 | 제약: `UNIQUE (event_key, recipient_id)` |
| `event_key` | 사건 중복방지 키 | TEXT |  | 필수 | 알림을 만든 사건의 ID와 알림 종류를 합친 값입니다(사건 ID 예: match_round.id, progress_event.id, verification_case.id, abuse_report.id). 같은 사건으로 같은 사람에게 알림이 두 번 만들어지지 않게 합니다.<br>제약: `UNIQUE (event_key, recipient_id)` |
| `kind` | 알림 종류 | TEXT |  | 필수 | [알림 종류와 탭](#알림-종류와-탭)을 참고합니다. |
| `case_id` | 관련 매칭 ID | UUID | FK → `match_case.id` | 선택 |  |
| `job_request_id` | 관련 공고 ID | UUID | FK → `job_request.id` | 선택 | 매칭이 없는 공고 알림(모집 상태, 운영 안내 등)을 공고에 연결합니다. |
| `verification_id` | 관련 검수 ID | UUID | FK → `verification_case.id` | 선택 |  |
| `report_id` | 관련 신고 ID | UUID | FK → `abuse_report.id` | 선택 |  |
| `created_at` | 생성 시각 | TIMESTAMPTZ |  | 필수 |  |
| `read_at` | 읽은 시각 | TIMESTAMPTZ |  | 선택 |  |

##### 알림 종류와 탭

[알림함](notification-api.md)에 쓰는 [서버 분류](../src/main/java/baton/batonback/notification/domain/inbox/NotificationKind.java)입니다. `SERVICE_NOTICE`는 알 수 없는 종류를 표시할 때 쓰는 기본값입니다. [이메일 발송 여부](notification-settings-api.md)는 별도로 판단합니다.

| 탭 | 구분 | 종류 |
| --- | --- | --- |
| 추천 | 추천과 모집 | `NEW_MATCH` 추천 도착<br>`RECONFIRM_REQUEST` 재응답 요청<br>`RESPONSE_DUE_SOON` 기한 하루 전<br>`MATCH_ENDED` 추천 종료<br>`CONDITION_ENDED` 조건 불일치 종료<br>`OPERATOR_NOTICE` 운영 안내<br>`JOB_AUTO_PAUSED` 마감으로 모집 중지 |
| 면접 | 일정 조율 | `MATCHED` 양측 면접 희망<br>`SLOT_SELECT_REQUEST` 후보 시간 선택 요청<br>`SLOT_REPROPOSE_REQUEST` 후보 전체 만료 후 재제시 요청<br>`SLOT_SELECTED` 강사 선택<br>`OTHER_SLOTS_REQUESTED` 다른 일정 요청<br>`INTERVIEW_CONFIRMED` 확정<br>`INTERVIEW_RESCHEDULED` 재조율 |
| 면접 | 변경과 동의 | `CONDITION_CHANGE_NOTICE` 조건 변경 후 면접 유지<br>`INTERVIEW_PLACE_CHANGED` 장소 변경<br>`INTERVIEW_CANCELLED` 취소<br>`INTERVIEW_CONDITION_CANCELLED` 조건 변경으로 취소<br>`DISCLOSURE_READY` 양측 공개 동의 완료<br>`INTERVIEW_NOT_HELD` 미진행 |
| 면접 | 채용 결과 | `RESULT_RECORD_REQUEST` 결정 전 3일 뒤 원장에게 한 번 안내<br>`NOT_HIRED` 미채용<br>`HIRING_CONFIRM_REQUEST` 채용 기록 확인 요청<br>`HIRING_CONFIRMED` 채용 확정<br>`HIRING_DISPUTED` 이의 접수<br>`HIRING_DISPUTE_RESOLVED` 이의 검토 완료<br>`HIRING_REVIEW_REQUIRED` 결과 확인 필요<br>`HIRING_REVIEW_RESOLVED` 결과 검토 완료 |
| 계정 | 학원과 회원 보호 | `VERIFICATION_RESULT` 검수 결과<br>`PROFILE_CHECK` 프로필 확인 요청<br>`REPORT_RESOLVED` 신고 처리 완료<br>`ACCOUNT_NOTICE` 이용 안내<br>`ACCOUNT_WARNING` 경고<br>`ACCOUNT_SUSPENDED` 정지<br>`SUSPENSION_REVOKED` 정지 해제<br>`SERVICE_NOTICE` 미등록 종류 표시용 기본값 |

#### notification_delivery (알림 발송)

알림 한 건을 한 채널로 내보낸 발송 기록입니다. 서비스 내 알림과 읽음 상태는 `notification`에 둡니다. 일시 실패 시 [자동 발송](sequence/08-notifications/02-external-delivery.md)은 최초 시도를 포함해 기본 4회까지입니다. 한도를 소진하면 [운영자](notification-email-admin-api.md)가 기존 행을 잠그고 한 번씩 추가 예약할 수 있습니다. 시도 횟수를 초기화하지 않으며 예약과 감사 기록을 함께 저장합니다. SMTP 전송 중에는 잠금을 유지하지 않습니다.

| 칸 | 뜻 | 타입 | 키 | 필수 | 설명 |
| --- | --- | --- | --- | --- | --- |
| `id` | 발송 건 ID | UUID | PK | 필수 |  |
| `notification_id` | 알림 ID | UUID | FK → `notification.id` | 필수 | 어느 알림의 발송인지 가리킵니다.<br>제약: `UNIQUE (notification_id, channel)` |
| `channel` | 발송 채널 | TEXT |  | 필수 | EMAIL(이메일) / PUSH(앱 푸시. 모바일 앱을 만들 때부터 사용)<br>같은 알림을 같은 채널로 두 번 만들지 않습니다.<br>제약: `UNIQUE (notification_id, channel)` |
| `delivery_state` | 발송 상태 | TEXT |  | 필수 | PENDING(예약·전송 중) / SENT(발송사 접수) / FAILED(자동 처리 종료) / SKIPPED(설정·기한·대상 제외) |
| `attempt_count` | 시도 횟수 | INTEGER |  | 필수 | 0부터 시작하며 메일 전송을 선점할 때마다 1 증가합니다. |
| `next_attempt_at` | 다음 시도 시각 | TIMESTAMPTZ |  | 선택 | 최초 예약 또는 재시도 시각입니다. 선점 중이거나 처리가 끝나면 비웁니다. |
| `lease_until` | 발송 작업 만료 | TIMESTAMPTZ |  | 선택 | 선점 후 60초입니다. 기한이 지나도록 결과가 없으면 접수 불명으로 종료합니다. |
| `provider_message_id` | 공급자 발송 ID | TEXT |  | 선택 |  |
| `last_error_code` | 최근 오류 코드 | TEXT |  | 선택 | SMTP_TEMPORARY / RETRY_EXHAUSTED / SMTP_REJECTED / ACCEPTANCE_UNKNOWN. 수동 예약은 결과가 나올 때까지 RETRY_EXHAUSTED를 유지합니다. 주소와 예외 원문은 저장하지 않습니다. |
| `created_at` | 생성 시각 | TIMESTAMPTZ |  | 필수 |  |
| `sent_at` | 접수 확인 시각 | TIMESTAMPTZ |  | 선택 | 발송사 접수에 성공한 경우에만 기록합니다. |
| `updated_at` | 변경 시각 | TIMESTAMPTZ |  | 필수 |  |

## 5. 여러 칸에 걸친 제약

칸 하나로 표현할 수 없는 제약입니다. ERDCloud의 관계선과 SQL 내보내기만으로는 이 제약을 다시 만들 수 없으므로 이 목록을 기준으로 합니다.

```text
복합 외래 키 4개 · PostgreSQL 기준
관계선은 마지막 참조 컬럼으로 연결합니다. 아래 조합 전체가 외래 키입니다.
auth_challenge (account_id, identity_id)
  → auth_identity (account_id, id)
interview (case_id, schedule_version, selected_slot_id)
  → interview_slot (case_id, schedule_version, id)
disclosure_consent (case_id, slot_id)
  → interview_slot (case_id, id)
abuse_report (target_case_id, target_round_id)
  → match_round (case_id, id)

전체 고유 제약 17개
auth_identity UNIQUE (account_id) — MVP 회원당 로그인 수단 최대 1개
auth_identity UNIQUE (provider, provider_subject)
auth_identity UNIQUE (account_id, id)
match_case UNIQUE (job_request_id, instructor_id) — 다시 추천되어도 같은 줄, 같은 매칭 번호
match_case UNIQUE (match_no)
match_round UNIQUE (case_id, round_no)
match_round UNIQUE (case_id, id)
job_request UNIQUE (public_no)
verification_case UNIQUE (root_case_id, round_no)
abuse_report UNIQUE (report_no)
abuse_report UNIQUE (reporter_id, request_id)
account_sanction UNIQUE (report_id)
interview_slot UNIQUE (case_id, schedule_version, id)
interview_slot UNIQUE (case_id, id)
notification UNIQUE (event_key, recipient_id)
notification_delivery UNIQUE (notification_id, channel) — 알림 한 건에 채널마다 발송 한 줄
instructor_excluded_academy UNIQUE (instructor_id, name_key, region_id) — 같은 이름·지역을 두 번 등록하지 않음

ERDCloud의 기본 관계/SQL 내보내기만으로 겹치는 복합 FK와 UNIQUE를 재현하지 못합니다.
정확한 컬럼 조합은 이 메모와 각 컬럼 설명을 기준으로 확인합니다.

부분 고유 인덱스
match_round (case_id) WHERE closed_at IS NULL — 매칭당 열린 회차 1개
progress_event (actor_id, (details->>'requestId')) WHERE event_type IN ('OPERATOR_NOTICE', 'INTERNAL_MEMO') — 운영자별 요청당 기록 1건
progress_event (actor_id, (details->>'requestId')) WHERE event_type = 'OPERATOR_RECOMMENDED' — 운영자별 요청당 추천 1건
disclosure_consent (case_id, side) WHERE ended_at IS NULL
account_block (blocker_id, blocked_id) WHERE ended_at IS NULL
terms_acceptance (account_id, terms_type, terms_version) WHERE withdrawn_at IS NULL

겹침 방지 · CHECK
job_slot EXCLUDE USING gist (job_request_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&)
instructor_slot EXCLUDE USING gist (instructor_id WITH =, weekday WITH =, int4range(start_min, end_min) WITH &&)
match_case CHECK (match_no BETWEEN 100000 AND 999999)
abuse_report CHECK (num_nonnulls(target_account_id, target_academy_id, target_job_id) = 1)
verification_case CHECK ((kind = 'ACADEMY' AND verification_type IS NOT NULL
  AND verification_type IN ('INITIAL', 'REVERIFICATION', 'REAPPLICATION'))
  OR (kind = 'INSTRUCTOR' AND verification_type IS NULL))
progress_event CHECK (num_nonnulls(case_id, job_request_id) = 1)
auth_identity CHECK (credential_version >= 1)
academy CHECK (verification_version >= 1)
match_round CHECK ((kind = 'RECONFIRM') = (changed_side IS NOT NULL))
match_round CHECK ((outcome IS NULL) = (closed_at IS NULL))
match_case CHECK ((state = 'CLOSED') = (close_reason IS NOT NULL) AND (state = 'CLOSED') = (closed_at IS NOT NULL))
disclosure_consent CHECK ((ended_at IS NULL) = (end_reason IS NULL))
region CHECK (id ~ '^[0-9]{10}$') — 법정동코드 10자리
region CHECK (level IN ('SIDO', 'SIGUNGU', 'EUPMYEONDONG'))
region CHECK ((level = 'SIDO') = (parent_id IS NULL)) — 시·도만 상위 지역이 없음
account CHECK (role IN ('OWNER', 'INSTRUCTOR', 'OPERATOR'))
account CHECK (status IN ('ACTIVE', 'SUSPENDED', 'WITHDRAWN'))
auth_identity CHECK (provider IN ('GOOGLE', 'KAKAO', 'NAVER', 'EMAIL'))
auth_identity CHECK ((provider = 'EMAIL') = (password_hash IS NOT NULL)) — 이메일 로그인만 비밀번호 해시를 가짐
auth_challenge CHECK (purpose IN ('EMAIL_VERIFY', 'PASSWORD_RESET', 'PHONE_VERIFY', 'NOTIFICATION_EMAIL_VERIFY'))
auth_challenge CHECK (purpose <> 'NOTIFICATION_EMAIL_VERIFY' OR (account_id IS NOT NULL AND identity_id IS NOT NULL))

조회용 인덱스 (고유 아님)
notification_delivery (next_attempt_at, id) WHERE delivery_state = 'PENDING' — 발송 대기 건만 담는 부분 인덱스
notification (recipient_id, created_at) — 알림함 목록
academy (name_key, region_id) — 제외할 학원 대조
academy (contact_key) — 제외할 학원 대조
region (parent_id) — 상위 지역의 아래 단계 목록
```

## 6. PostgreSQL에 두지 않는 것

로그인은 JWT + Redis 로그인 기록 방식입니다.

| 구성 | 설명 | 저장 위치 |
| --- | --- | --- |
| access 토큰 | 요청마다 보내는 짧은 로그인 증명입니다. 서명된 JWT이며 회원 ID(`sub`), 역할, `sid`, `credential_version`과 표준 항목(발급자 `iss`, 대상 `aud`, 발급 시각 `iat`, 만료 시각 `exp`)만 담습니다. RS256(RSA 2048비트 이상)으로 서명하고 `kid`로 키를 구분해 교체합니다. 유효 시간은 10분입니다 | 웹은 쿠키, 앱은 기기의 보안 저장소 |
| refresh 토큰 | access 토큰을 다시 받는 데 쓰는 값입니다. 쓸 때마다 새 값으로 바뀝니다 | 웹은 쿠키, 앱은 기기의 보안 저장소 |
| 로그인 기록 | 기기별 로그인 한 건(`sid`)의 기록입니다. 현재·직전 refresh 토큰의 해시, 회원 ID, 로그인 당시 `credential_version`, 만료 시각을 담습니다. 웹은 쓰지 않은 지 14일 또는 로그인한 지 30일, 앱은 쓰지 않은 지 30일 또는 로그인한 지 90일이 지나면 끝납니다. 웹에서 "로그인 상태 유지"를 선택하지 않으면 24시간까지만 유지합니다 | Redis |

- 요청마다 JWT 서명과 만료 → 회원 상태와 `auth_identity.credential_version` → Redis의 로그인 기록 → 기능 권한 순서로 검사합니다.
- 직전 refresh 토큰이 유예 시간(10초) 뒤에 다시 쓰이면 탈취를 의심해 그 로그인 기록을 지웁니다. 유예 시간 안에 다시 오면 같은 화면의 중복 요청으로 보고 거절만 하며 로그인 기록은 지우지 않습니다.
- Redis에는 외래 키가 없습니다. [운영 기준](infrastructure.md#5-데이터-보존과-복구)에 따라 메모리만 사용하며 AOF·RDB 및 S3 백업을 사용하지 않습니다. 접근 실패 시 503과 함께 쿠키를 유지합니다. 정상 조회에서 로그인 기록이 없으면 401로 다시 로그인하게 합니다.
- 서명 키는 6개월마다 직접 교체하고, 유출이 의심되면 즉시 교체합니다.
- 일회성 인증 요청(`auth_challenge`)은 PostgreSQL에 둡니다.
- [알림 이메일 확인](sequence/01-auth/04c-notification-email.md)은 회원과 주소별로 발송을 제한합니다. 새 요청을 발급하면서 같은 로그인 수단의 이전 알림 확인 링크만 무효화합니다. 확인 전까지 기존 `account.email`과 `email_verified_at`을 유지합니다.
- [소셜 탈퇴](sequence/07-safety/04b-social-withdrawal.md)에서는 Redis에 기기별 시작 정보는 10분, 최종 확인에 쓸 인가 코드와 검증 정보는 최대 60초만 둡니다. 로그인, 가입 대기, 최종 확인용 키를 구분합니다. 제공자 접근·갱신 토큰은 저장하지 않습니다.
- [가입 인증 메일 재발송](sequence/01-auth/02b-email-verification-resend.md) 제한은 Redis에 둡니다. 새 링크를 발급해도 기존 링크는 유지하며, 최초 성공 때 다른 미사용 이메일 인증 요청을 무효화합니다.
- 처리 흐름은 [로그인 시퀀스 문서](sequence/01-auth/03-email-login.md)에 있습니다.

## 7. 변경 이력

| 날짜 | 내용 |
| --- | --- |
| 2026-12-31 | [회원 탈퇴와 보관 기한](privacy-retention.md)에 따른 회차 종료 시각, 검수·신고 파기 시각과 연도별 신고 번호 순번을 추가했습니다. |
| 2026-12-30 | 구현 기준으로 집계와 검수·신고·제재 해제 항목, 복합 참조, 알림 코드를 정리했습니다. DB 변경은 없습니다. |
| 2026-12-29 | [직접 추천 중복 방지 인덱스](../src/main/resources/db/migration/matching/V20261229102400__index_operator_recommendations.sql). 운영자 전용 진행 이력에 요청·임시 후보·회차 번호를 기록합니다. |
| 2026-12-28 | [알림 이메일 인증 목적 추가](../src/main/resources/db/migration/account/V20261228093000__verify_notification_email.sql). 해당 목적에서 회원과 로그인 수단을 필수로 검사합니다. 테이블·컬럼 추가는 없습니다. |
| 2026-12-27 | `notification_delivery`의 선점 기한, 이메일 발송 상태와 자동 재시도 기준을 명시했습니다. 스키마 변경은 없습니다. |
| 2026-12-18 | 회원 테이블 4개(`account`, `auth_identity`, `auth_challenge`, `terms_acceptance`) 구현에 맞춰 설명과 제약을 추가(테이블·칸·관계 추가 없음). CHECK 5개 추가(역할, 이용 상태, 로그인 공급자, 인증 목적의 값 목록과 "이메일 로그인만 비밀번호 해시를 가짐"). 약관 종류와 첫 버전, 이메일 저장 형식, 비밀번호·토큰의 해시 방식, 링크 유효 시간(이메일 인증 24시간, 비밀번호 재설정 30분), 가입 직후의 회원 상태와 개인정보 버전을 적음. 서명 키 교체 주기 확정(6개월, 유출 의심 시 즉시) |
| 2026-12-18 | `region` 구현에 맞춰 설명과 제약을 추가(테이블·칸·관계 추가 없음). 지역 코드는 법정동코드 10자리, 첫 버전은 구미 지역만 넣음. CHECK 3개(코드 자릿수, 단계 값, 시·도만 상위 지역 없음)와 조회용 인덱스 `region (parent_id)` 추가 |
| 2026-12-18 | 설명만 변경(테이블·칸·관계 추가 없음). 잠금 표에 `instructor_profile` 줄 잠금 추가: 추천 저장과 학원 제외 등록이 겹치지 않게 그 강사의 프로필 줄을 먼저 잠금. access 토큰에 담는 항목에 표준 항목(`iss`, `aud`, `iat`, `exp`) 명시 |
| 2026-12-17 | 정지 확인 방식 확정. `account` 모듈은 `account_sanction`을 직접 읽지 않고 `SuspensionQuery`(구현은 `safety`)로 유효한 정지를 확인. 정지는 즉시 시작. 설명 3개(`account.status`, `auth_identity.credential_version`, `account_sanction.starts_at`)만 고쳤으며 테이블·컬럼·관계 추가 없음 |
| 2026-12-17 | 거절 즉시 종료, 채용 이의 접수·운영자 결정, Redis 메모리 전용 정책 반영. 기존 TEXT 값과 설명을 갱신했으며 테이블·컬럼·관계 추가 없음 |
| 2026-12-17 | 테이블 1개 추가: `notification_delivery`(알림 발송). `notification`의 발송 관련 칸 6개를 이 테이블로 옮김. 칸 13개 추가: 잠금 버전 `row_version`(`account`, `academy`, `verification_case`, `abuse_report`, `job_request`), `verification_case.submitted_snapshot`, `academy.name_key`, `academy.contact_key`, `instructor_excluded_academy.region_id`, `match_case`의 채용 확인 칸 4개(`hiring_confirm_due_at`, `hiring_confirmed_at`, `hiring_disputed_at`, `hiring_dispute_reviewed_at`). 값 목록에 `ACADEMY_EXCLUDED`, `EXCLUDED_AUTO_CLOSED`, `HIRING_DISPUTED`, `AUTO_PAUSED`와 알림 종류 2개(`HIRING_CONFIRM_REQUEST`, `JOB_AUTO_PAUSED`)를 추가. 제외할 학원의 식별 기준을 "이름 또는 전화번호"에서 "이름과 지역이 모두 같거나 전화번호가 같음"으로 변경. JWT 서명 방식(RS256)과 토큰 유효 시간 확정. 미정이던 "신청 회차별 입력값 보관 위치"는 `submitted_snapshot`으로, "JPA 사용 여부와 DB 마이그레이션 도구"는 JPA와 Flyway로 확정 |
| 2026-12-14 | `verification_file` 삭제(학원 인증에서 서류 파일을 받지 않음). 칸 7개 추가: `auth_identity.credential_version`, `academy.representative_name`, `academy.opened_on`, `academy.verification_version`, `notification.job_request_id`, `abuse_report.reported_snapshot`, `job_request.condition_changed_at`. 값 목록에서 `CONTINUE_CHECK`와 `CONDITION_STOPPED`를 빼고 `INTERVIEW_CANCELLED`, `CANCELLED`, `MATCH_CLOSED`와 알림 종류 4개를 추가. 로그인을 Redis 세션에서 JWT + Redis 로그인 기록으로 변경 |
| 2026-12-06 | v3 작성. 매칭 방식을 "원장이 후보를 골라 제안"에서 "서버가 양쪽에 동시에 추천"으로 변경 |

### 2026-12-23 회원 보호 구현

[신고](../src/main/resources/db/migration/safety/V20261223224500__create_abuse_report.sql)와 [제재](../src/main/resources/db/migration/safety/V20261223225000__link_sanction_review.sql) 마이그레이션에서 `abuse_report`의 요청 ID와 회차 ID, `account_sanction`의 해제 담당자와 근거를 추가했습니다. 신고 접수 및 제재의 외래 키, 같은 매칭과 회차의 복합 외래 키를 함께 검사합니다. 탈퇴 시 기존 `account.withdrawn_at`을 사용합니다. 정지·탈퇴로 강사가 확인할 수 없는 채용은 `UNDER_REVIEW`로 남기고 실제 이의 시각을 만들어 넣지 않습니다.

## 8. 아직 정하지 않은 것

- 강사 확인 대기 중 표시 문구와 최종 확정 후 결과 정정 가능 여부·기한.
- 강사 검수에서 `verification_case.submitted_snapshot`에 담을 항목.
- 데이터 보관·삭제 기간. 해당 기능을 구현하기 직전에 정합니다.
