# 바톤 백엔드 아키텍처

최종 수정 2027-01-02 · 구현하면서 달라지는 부분은 이 문서를 함께 고친다.

`baton-back`에서 코드를 쓰는 사람과 AI 에이전트가 **코드를 쓰기 전에** 읽는 기준이다. 규칙을 먼저 적고 이유를 짧게 붙였다.

| 알고 싶은 것 | 볼 문서 |
| --- | --- |
| 테이블과 칸, 잠금·삭제 규칙 | [ERD 설명](erd.md) |
| 기능별 처리 순서 | [시퀀스 다이어그램](sequence/README.md) |
| 무엇을 만들어야 하는가 | [기능 요구사항](functional-requirements.md) |
| API의 공통 형식 | [API 규칙](convention/api-convention.md) |

## 1. 먼저 지킬 규칙

1. 모든 코드는 "이 단계에서 누가 상대방의 어떤 정보를 볼 수 있는가?"를 기준으로 확인한다.
2. 코드는 기능 모듈 하나에 속한다. 다른 모듈은 그 모듈의 `api` 패키지로만 쓴다.
3. `domain` 패키지에는 Spring과 JPA를 쓰지 않는다.
4. 값을 바꾸는 처리는 도메인 객체를 거친다. 화면용 조회는 도메인 객체를 거치지 않고 필요한 값만 읽는다.
5. DB 접근은 JPA만 쓴다. jOOQ와 QueryDSL을 추가하지 않는다.
6. 테이블은 Flyway 스크립트로만 만들고 바꾼다. JPA가 테이블을 만들거나 고치게 하지 않는다.
7. 업무 변경과 알림 기록은 같은 트랜잭션에 넣고, 이메일 발송은 커밋 뒤에 한다.
8. 매칭 내부의 회차·면접·동의를 변경하기 전에 `match_case`를 잠근다. 공고까지 변경하면 [잠금 순서](#7-트랜잭션-이벤트-잠금)를 따른다.
9. 이 문서에 없는 기술이나 구조를 새로 들이지 않는다. 필요하면 사용자에게 먼저 묻는다.
10. [아직 정하지 않은 것](#9-아직-정하지-않은-것)은 임의로 정하지 않고 사용자에게 묻는다.

## 2. 전체 구조

Gradle 모듈 하나로 된 Spring Boot 프로그램 하나다. 그 안을 기능별 패키지(모듈)로 나누는 **모듈러 모놀리식** 구조다. 모듈 사이의 경계는 Spring Modulith가, 계층 규칙은 ArchUnit이 테스트로 검사한다. Gradle 멀티 모듈과 서비스 분리(MSA)는 필요해지면 검토한다.

| 구분 | 사용하는 것 |
| --- | --- |
| 언어와 프레임워크 | Java 21, Spring Boot, Spring MVC, Spring Security (버전은 `build.gradle` 기준) |
| 데이터 | PostgreSQL 18, JPA(Hibernate), Flyway, Redis(로그인 기록) |
| 검사와 테스트 | Spring Modulith, ArchUnit, JUnit, Testcontainers |

루트 패키지는 `baton.batonback`이고 그 바로 아래 패키지 하나가 모듈 하나다.

| 모듈 | 맡는 일 | 맡는 테이블 | 쓸 수 있는 모듈 |
| --- | --- | --- | --- |
| `shared` | 모든 모듈이 쓰는 작은 공통 타입 (오류 코드, 업무 예외 등) | 없음 | 없음 |
| `platform` | 메일 발송, Redis, 보안 설정, 공통 오류 처리 같은 기술 기반 | 없음 | `shared` |
| `region` | 지역 코드 | `region` | 없음 |
| `audit` | 접근·운영 감사 기록 | `audit_event` | 없음 |
| `account` | 회원, 로그인, 약관, 보안 설정 | `account`, `auth_identity`, `auth_challenge`, `terms_acceptance` | `audit` |
| `notification` | 알림함, 외부 발송 | `notification`, `notification_delivery` | `account`, `audit` |
| `academy` | 학원, 인증 검수 | `academy`, `verification_case` | `account`, `region`, `audit`, `notification` |
| `instructor` | 강사 프로필과 희망 조건, 제외할 학원 | `instructor_profile`, `instructor_region`, `instructor_slot`, `instructor_subject_grade`, `instructor_excluded_academy` | `account`, `region` |
| `safety` | 차단, 신고, 제재 | `account_block`, `account_sanction`, `abuse_report`, `report_number_counter` | `account`, `audit`, `notification` |
| `job` | 구인 공고, 게시판 | `job_request`, `job_subject`, `job_grade`, `job_slot`, `job_event` | `academy`, `region`, `notification`, `audit` |
| `matching` | 추천, 면접 의사, 면접, 정보 공개, 결과 | `match_case`, `match_round`, `progress_event`, `interview`, `interview_slot`, `disclosure_consent` | `job`, `instructor`, `academy`, `account`, `safety`, `notification`, `audit`, `region` |

- 기능 모듈은 표에 적지 않아도 모두 `shared`와 `platform`을 쓸 수 있다. `platform`은 `shared`만 쓰고, `shared`는 다른 모듈을 쓰지 않는다.
- 표의 "쓸 수 있는 모듈"에 없는 모듈은 쓰지 않는다. 표를 바꿔야 하면 사용자에게 먼저 묻는다.
- 표의 방향을 거슬러야 하는 일은 [6장](#6-모듈-사이의-규칙)의 방법으로 푼다.

## 3. 코드를 두는 위치

모듈 안은 다섯 패키지로 나눈다. `matching` 모듈의 예다.

```text
matching/
├── api/               다른 모듈에 내주는 인터페이스, 공개 이벤트, 공개 DTO
├── domain/            업무 규칙. 애그리거트별 하위 패키지 (matchcase/, progress/, policy/)
├── application/       command/, query/, port/, listener/, schedule/
├── infrastructure/    persistence/, query/, module/
└── web/               컨트롤러, 요청·응답 DTO
```

애그리거트는 "함께 바뀌어야 하는 객체 묶음"이다. 예: 매칭(`MatchCase`) 하나와 그 안의 추천 회차, 면접, 면접 후보 일정, 정보 공개 동의.

| 쓰려는 코드 | 두는 곳 |
| --- | --- |
| 업무 규칙, 상태 변경, 값 객체 | `domain/<애그리거트>/` |
| 저장소 인터페이스 | `domain/<애그리거트>/` (구현은 `infrastructure/persistence/`) |
| 값을 바꾸는 처리 한 건 (트랜잭션의 시작과 끝) | `application/command/` |
| 화면용 조회의 인터페이스와 결과 DTO | `application/query/` |
| 다른 모듈이나 외부를 부르는 창구(포트) | `application/port/` |
| 이벤트를 받아 처리하는 코드 | `application/listener/` |
| 정기 작업 | `application/schedule/` |
| JPA 엔티티, 매퍼, 저장소 구현 | `infrastructure/persistence/` |
| 화면용 조회의 JPA 구현 | `infrastructure/query/` |
| 다른 모듈의 `api`를 부르는 포트 구현, 다른 모듈의 `api`에 있는 인터페이스의 구현 | `infrastructure/module/` |
| 컨트롤러, 요청·응답 DTO | `web/` |
| 다른 모듈이 써도 되는 것 | `api/` |

의존 방향은 `web` → `application` → `domain`, `infrastructure` → `application`·`domain`이다. `domain`은 아무 계층에도 의존하지 않는다.

## 4. 도메인 객체와 JPA 엔티티

규칙은 하나다. **`domain` 패키지에는 Spring과 JPA의 코드를 쓰지 않는다.** 규칙을 DB 없이 빠르게 테스트하고, JPA가 요구하는 형식이 규칙 코드에 섞이지 않게 하기 위해서다.

구성의 무게는 데이터의 성격에 따라 셋으로 나눈다.

| 성격 | 구성 | 예 |
| --- | --- | --- |
| 상태가 바뀌고 규칙이 있는 애그리거트 | 도메인 객체 + JPA 엔티티 + 둘을 옮겨 담는 매퍼 | 매칭 묶음, 구인 공고, 학원, 검수 |
| 쌓기만 하고 고치지 않는 기록 | Java `record` + 단순 저장 | `progress_event`, `job_event`, `audit_event` |
| 기준 데이터 | 읽기 전용 | `region` |

어느 테이블이 어디에 속하는지는 그 기능을 구현할 때 확정한다. 위는 예시다.

확정한 것: `account`와 `auth_identity`(회원 묶음), `auth_challenge`는 도메인 객체 + JPA 엔티티 + 매퍼로 둔다. `terms_acceptance`는 동의 시 추가하고 회원 탈퇴 시 파기한다. `region`은 읽기 전용 기준 데이터다.

[소셜 로그인](social-login-api.md)은 `account`의 `SocialClient`를 통해 제공자와 코드를 교환한다. 외부 요청을 마친 뒤 짧은 DB 트랜잭션에서 로그인 수단과 회원을 잠근다. `LoginService`가 이메일·소셜 로그인 모두에서 자격과 제재를 재확인하고 바톤 토큰을 발급한다. 임시 인증·가입 정보와 기기별 로그인 기록은 각각 별도의 Redis 키를 사용한다.

`SocialSignUpService`는 가입 허용 여부와 입력값을 검사한 뒤 Redis에서 가입 정보를 한 번만 꺼낸다. `SocialRegistration`은 회원·소셜 로그인 수단·약관 동의를 한 트랜잭션에서 저장한다. 같은 소셜 계정으로 동시에 가입하면 `(provider, provider_subject)` 고유 제약으로 중복을 막는다. 가입 커밋 뒤 별도 트랜잭션에서 `SocialMemberLogin`을 호출한다. 이때 기기 기록을 만들지 못하면 토큰을 전달하지 않는다. 가입한 회원은 다음 인증에서 기존 회원으로 로그인할 수 있다.

[소셜 회원의 수신 주소](sequence/01-auth/04c-notification-email.md)는 `NotificationEmailService`에서 관리한다. 로그인 수단, 회원, 인증 요청 순서로 잠그고 본인과 인증 목적을 대조한다. 확인에 성공하면 링크 소비와 주소를 한 번에 저장한다. 인증 메일은 커밋 후 기존 발송기를 사용한다.

[소셜 탈퇴](sequence/07-safety/04b-social-withdrawal.md)는 계정과 기기 번호를 요청에 연결한다. 콜백은 최종 확인만 준비한다. `SocialWithdrawalService`는 명시적인 확인 뒤 외부에서 코드를 교환한다. `AccountWithdrawal`이 잠금 후 가입한 소셜 신원과 기기 상태를 검사하고 기존 탈퇴 처리를 커밋한다. 이후 `SocialDisconnect`가 외부 연결 해제 결과를 별도로 확인한다.

[이메일 알림 설정](notification-settings-api.md)은 `account` 모듈의 `NotificationSettings`로 관리한다. 설정을 저장할 때 회원의 `row_version`으로 동시 수정을 검증하고, 공개 정보의 `info_version`은 유지한다. 다른 모듈은 `AccountContact`를 통해 주제별 수신 가능 여부를 확인한다. 발송할 때는 회원 모듈이 활성 상태·인증·설정을 다시 확인하고, 이메일 주소를 밖으로 반환하지 않는 `Mailbox`를 제공한다.

학원과 검수는 각각 도메인 객체와 엔티티를 나눈다. 검수 결과가 확정될 때 알림과 이메일 발송 대기까지 같은 트랜잭션에서 추가한다. 검수 상세와 사유 이력에는 감사 기록도 남긴다. 마이그레이션 순서상 구인·매칭·신고를 도입할 때 `notification`의 대응 외래 키를 추가한다.

[알림함](notification-api.md)은 `notification`에서 수신자별로 목록에 필요한 값만 읽는다. `NotificationKind`가 공개 문구와 분류를 정한다. 알림함은 이메일 설정이나 `notification_delivery`의 발송 여부로 필터링하지 않는다.

읽음 처리는 수신자와 `read_at IS NULL`을 같은 갱신문에서 검사한다. 개별 읽기와 전체 읽기가 겹쳐도 최초 시각을 보존한다. `NotificationRead`가 허용한 이동 화면과 식별자만 돌려주며, 상세 열람 권한은 해당 모듈이 다시 확인한다.

[운영자 재발송](notification-email-admin-api.md)은 기존 이메일 행을 잠그고 상태와 누적 시도 횟수를 확인한다. 한도 소진 건을 다시 예약할 때 `audit.api.AuditTrail`로 담당자와 발송 ID를 같은 트랜잭션에 남긴다. 예약 요청은 SMTP를 호출하지 않는다. 커밋 후 발송 작업이 자격과 유효 기한을 다시 확인한다.

[구인 공고](job-api.md)는 초안부터 모집 종료까지 `JobRequest`가 상태 전환을 판단하고 `JobRequestJpaEntity`로 저장한다. 과목·수강 대상·시간표는 공고와 함께 변경하는 값으로 저장하고 공고의 `row_version`으로 동시 수정을 검사한다. `academy.api.OwnedAcademies`에서 소유권·인증 승인과 문구 검사 기준을 받는다. 모집 상태·공개 설정이 바뀌면 같은 트랜잭션에서 `JobEvent` 레코드를 `job_event`에 추가한다.

추천 후보는 `CandidateSelection`이 각 모듈의 `api`에서 읽는다. 과목·대상 조합이 겹치는 강사를 페이지로 나누고, 회원 상태·양방향 차단·정지·제외 학원·이전 매칭을 묶음 단위로 확인한다. 학원 모듈은 이름·소재지와 전화번호를 비교할 함수만 제공하고 강사 모듈 안에서 대조한다. [회원 차단](safety-api.md)은 `safety.api.BlockMatches`를 `matching`이 구현한다. 강사 프로필과 매칭을 잠그고 차단과 면접 취소·동의 종료·감사 기록을 함께 커밋한다. 신고 대상은 `ReportEvidence`와 `ReportHistory`로 매칭 당사자와 회차를 확인한다. [운영자 조치](safety-api.md)는 신고 버전과 담당자를 검사하고, 각 정지를 `account_sanction.report_id`로 신고 한 건과 연결한다.

정지 시 계정 행을 먼저 잠그고 `AccountRestricted`를 동기 처리한다. 학원 모듈은 소유 학원 ID만 구인 모듈로 전한다. 원장 공고 또는 강사 프로필을 먼저 중지한 뒤 매칭 ID 순으로 잠그고 면접, 동의, 알림, 채용 확인을 정리한다. 모집 시작·재개는 원장 계정 공유 잠금으로, 구직 시작은 프로필 잠금 후 회원 재검사로 제한과 순서를 맞춘다. 로그인과 재발급은 로그인 수단 뒤 회원을 잠근다. 정지 종료는 마지막 유효 정지가 끝난 뒤에만 허용한다.

[탈퇴](sequence/07-safety/04-account-withdrawal.md)는 모집 중지 공고까지 종료한다. 기존 종료 절차가 끝나면 `MemberErasure`에 각 모듈이 동기적으로 응답한다. 원장·강사의 개인정보와 업무 사본, 로그인 수단을 지우고 감사와 함께 커밋한다. 웹·앱 모든 기기의 Redis 로그인 기록은 커밋 뒤에 정리한다. 정리가 실패해도 탈퇴 상태와 로그인 수단 삭제로 재발급과 접근을 차단한다.

[보관 기한](privacy-retention.md)은 요청 시각에 우선 확인한다. 신규 탈퇴와 파기는 같은 트랜잭션에서 처리한다. `PrivacyScheduler`는 기동 후 작업 담당이 되면 미처리 탈퇴 건을 한 번 점검한다. 매일 서울 시각 03:00에 공개 동의·조건, 신고 자료, 매칭 결과를 순서대로 정리하며 각 묶음은 독립 트랜잭션에서 처리한다. `PrivacyMonitor`는 각 작업의 결과를 기록하고 실패할 때만 운영자 알림을 요청한다.

정리 실패 알림은 파기 트랜잭션과 분리해 활성 운영자별로 저장한다. `PrivacyFailureKey`는 기존 `notification.event_key`에 알림 종류, 정해진 작업 코드와 실패 사건 UUID를 담는다. 이전 키는 공통 안내로 표시한다. [운영자 홈의 조회와 읽음](notification-api.md#운영자-홈의-개인정보-정리-실패-알림)은 수신자와 현재 역할을 함께 확인하며, 다른 모듈의 업무 목록이나 외부 발송 대기를 만들지 않는다.

`MatchRetention`은 신고와 공고의 보존 필요 여부를 각 모듈의 공개 API로 확인한다. 신고 번호 발급은 신고 자료가 만료된 뒤에도 연도별 마지막 순번을 사용한다.

매칭은 `MatchCase` 하나의 애그리거트다. 추천 회차, 면접, 면접 후보 일정, 정보 공개 동의를 `MatchCase`를 통해서만 바꾼다. 불러올 때는 현재 상태에 필요한 것만 읽고 지난 회차 전체를 읽지 않는다.

규칙은 도메인 객체의 메서드에 둔다. 서비스 클래스에 `if`로 흩어 놓지 않는다.

[익명 추천 조회](recommendation-api.md)는 로그인한 당사자의 열린 회차 중 기한이 남은 것만 읽는다. 전체 정렬에는 회차 ID와 추천 등급, 사본의 협의 항목을 사용한다. 계정 상태와 차단 여부를 묶어서 확인한 뒤 해당 페이지의 조건 사본만 복원한다. 정렬 정보와 상세 조건을 같은 시점에 읽도록 읽기 전용 `REPEATABLE_READ` 트랜잭션에서 처리한다.

### 추천 응답을 처리하는 순서

1. 매칭 당사자를 확인하고 `match_case`를 잠근 뒤 요청의 회차 ID가 최신 회차와 같은지 다시 확인한다. 이미 처리한 같은 응답은 결과만 반환한다.
2. 열린 회차에서만 기한 전에 응답을 받는다. 기한에 도달하면 무응답 종료를 적용한다. 바뀐 회차나 닫힌 회차에는 기록하지 않는다.
3. 상대가 미응답인 동안 기한 전에는 희망을 거절로 바꿀 수 있다. 거절하면 즉시 종료하고 자리를 비운다. 양쪽이 희망하면 면접 조율을 시작한다.
4. 거절·만료 처리와 이력·알림 기록을 함께 커밋한 뒤 [추천 작업](sequence/04-matching/01-recommendation-create.md)이 빈자리를 다시 계산한다.

[응답 API](recommendation-api.md)는 제3자를 먼저 걸러 내고 강사 프로필, 매칭 순서로 잠근다. `MatchCase.Current`가 상태를 판단한다. 기한에 도달한 새 요청은 만료 처리를 먼저 커밋한 뒤 컨트롤러가 409로 응답한다. 학원 제외도 같은 순서로 처리하며 조율 중이면 기존 회차의 성사 기록을 보존하고 면접을 취소한다.

[응답](sequence/04-matching/02-recommendation-response.md)과 [만료](sequence/04-matching/03-response-expiry.md)는 같은 잠금 순서와 종료 기준을 쓴다.

[면접 API](interview-api.md)는 성사된 최신 추천의 익명 조건과 현재 일정 회차만 보여 준다. `InterviewAccess`에서 당사자와 학원 승인·제외·차단·제재를 확인한다. 면접 상세와 본인 미리보기는 원장에게만 장소를 반환한다. 후보 제시는 강사 프로필과 매칭을 순서대로 잠그고 `MatchCase.Current`와 `InterviewSchedule`에서 재전송·회차·시간을 검사한다. 후보와 진행 이력, 서비스 알림을 한 트랜잭션으로 저장한다.

## 5. 변경과 조회

| 종류 | 흐름 | 규칙 |
| --- | --- | --- |
| 변경 | `web` → `application/command` → 도메인 객체 → 저장소 | 도메인 객체를 불러와 메서드를 호출하고 저장한다. 엔티티의 값을 서비스에서 직접 바꾸지 않는다 |
| 조회 | `web` → `application/query` → `infrastructure/query` | 화면에 필요한 값만 DTO로 바로 읽는다. 조회 코드는 값을 바꾸지 않는다 |

- 조회는 JPQL의 DTO 조회를 기본으로 하고, 복잡하면 SQL을 직접 쓰는 방식(Native Query)을 쓴다.
- DB는 PostgreSQL 하나다. 조회용 DB를 따로 두지 않는다.

### 비공개 원칙을 코드에서 지키는 방법

- 응답 DTO를 단계별로 따로 둔다. 공개 전 단계의 DTO에는 이름·학원명·연락처·주소·면접 장소 필드 자체를 두지 않는다. 값을 비워서 가리지 않는다.
- 매번 당사자, 양측 동의, 동의한 일정과 현재 선택된 확정 일정의 일치, 정보 버전, 이용·검수·차단 상태를 확인한다. 채용 이의 접수 시 노출을 즉시 중단하고 최종 결정으로 동의를 복원하지 않는다.
- 상대의 회원 ID나 학원 ID처럼 사람이나 학원을 가리키는 값은 공개 전 응답에 넣지 않는다. 매칭 ID와 매칭 번호만 쓴다.
- 로그에 이름, 연락처, 주소, 사업자등록번호, 토큰, 비밀번호를 남기지 않는다.
- PostgreSQL은 제약에 걸린 저장의 오류 문구 끝에 그 줄의 값을 붙인다. 이 값이 로그에 남지 않도록 드라이버 설정(`logServerErrorDetail=false`)으로 세부 정보를 뺀다. 제약 이름은 남는다.
- 다른 모듈에 내주는 `api`의 DTO에도 필요한 값만 담는다. 추천을 만드는 코드가 학원명을 읽을 수 있으면 안 된다.

## 6. 모듈 사이의 규칙

- 다른 모듈의 `domain`, `application`, `infrastructure`, `web`을 직접 쓰지 않는다. `api`만 쓴다.
- 다른 모듈의 저장소를 주입받지 않는다. 다른 모듈의 테이블을 직접 조회하지 않는다.
- JPA 엔티티는 다른 모듈의 엔티티를 연관 관계로 가리키지 않는다. ID 값만 가진다. DB의 외래 키는 ERD대로 둔다.
- 모듈마다 `package-info.java`에 쓸 수 있는 모듈을 선언하고, `api` 패키지를 공개 인터페이스로 표시한다. 선언은 2장의 표와 같아야 한다.
- 표에는 있지만 아직 코드가 없는 모듈은 선언에 적지 않는다. Spring Modulith가 없는 모듈 이름을 적은 선언을 거절하기 때문이다. 그 모듈의 코드를 만들 때 선언에 추가한다. 빠뜨리면 `ModuleBoundaryTests`가 실패한다.
- `shared`와 `platform`은 `api` 패키지를 두지 않는다. 다른 모듈이 쓰는 타입은 모듈 패키지 바로 아래에 두고, 하위 패키지(`platform`의 `web`, `security` 등)는 모듈 안에서만 쓴다.

```java
// matching/package-info.java (형태 예시. 애너테이션은 구현할 때 Spring Modulith 문서로 확인한다)
@ApplicationModule(allowedDependencies = {"job::api", "instructor::api", "academy::api", "account::api",
        "safety::api", "notification::api", "audit::api", "region::api", "shared", "platform"})
package baton.batonback.matching;
```

표의 방향을 거슬러야 할 때는 두 방법 가운데 하나를 쓴다.

| 방법 | 쓰는 때 | 예 |
| --- | --- | --- |
| 이벤트 | 아래쪽 모듈에서 일어난 일을 위쪽 모듈이 처리해야 할 때 | 강사가 제외할 학원을 등록하면 `instructor`가 이벤트를 내고 `matching`이 진행 중인 추천과 예정된 면접을 종료한다. 진행한 면접은 보존하고 양측 동의를 종료한다 |
| 인터페이스를 아래쪽에 두기 | 아래쪽 모듈이 위쪽 모듈의 계산 결과가 필요할 때 | 조건을 바꾸기 전에 "취소·유지되는 면접"을 보여 주려면 `job`의 `api`에 인터페이스를 두고 `matching`이 구현한다. 정지 여부도 같다. `account`의 `api`에 `SuspensionQuery`를 두고 `safety`가 구현한다. `account`는 `account_sanction`을 직접 읽지 않으며, 다른 모듈은 회원의 이용 상태를 `account`의 `api`로 확인한다([정지 확인](sequence/01-auth/05-session-request.md)) |

## 7. 트랜잭션, 이벤트, 잠금

트랜잭션은 "모두 성공하거나 모두 취소되는 처리 묶음"이다. 시작과 끝은 `application/command`에 둔다.

**같은 트랜잭션에 넣는 것**

- 업무 변경과 그 진행 이력, 알림 기록(`notification`, `notification_delivery`)
- 조건 저장과 "다시 묻기"(기존 회차 종료, 새 회차 생성)
- 미채용·면접 취소·미진행 종료와 양측 동의 종료. 일반적인 채용 확정 때는 유효한 동의를 유지한다.
- 채용 이의 접수와 `UNDER_REVIEW` 전환, 양측 동의 종료, 원장 알림과 이력 기록. 운영자의 최종 결정은 별도 요청에서 결과·종료 상태·근거·양측 알림을 함께 저장한다.
- 학원 제외 등록과 진행 중인 추천·예정된 면접 종료, 진행한 면접과 채용이 확정된 매칭에 남은 양측 공개 동의 종료
- 공개 정보 변경과 해당 측의 동의 종료. `InstructorContactChanged`와 `AcademyChanged`를 같은 트랜잭션에서 처리한다. 재검수·일정 재조율·취소 때는 양쪽의 동의를 함께 종료한다.
- 동의 저장 및 감사 기록, 양측 동의가 성립할 때의 서비스 알림 두 건
- 다른 모듈의 처리가 함께 성공해야 하면 같은 트랜잭션에서 도는 이벤트로 연결한다. 이 이벤트는 `@EventListener`로 받는다. 발행한 쪽의 트랜잭션 안에서 바로 실행되고, 실패하면 함께 취소된다

**커밋 뒤에 하는 것**

- 이메일 발송. 한번 보낸 메일은 취소할 수 없고, 발송 실패 때문에 업무 결과를 되돌리지 않는다.
- 거절·무응답으로 추천 자리가 비면 커밋 직후 다른 후보를 찾는다. 재시도 시 현재 자격과 빈자리를 다시 확인한다.
- 커밋 뒤 작업은 넘겨받은 값이 아니라 **DB에 저장된 상태를 다시 읽어** 처리한다. 발송 작업은 `notification_delivery`의 발송 대기 건을 읽는다. 그래서 보낼 일을 따로 적는 테이블(Outbox)을 두지 않는다.
- `notification`의 `MatchMailEligibility`를 `matching`에서 구현한다. 추천 회차, 면접 일정과 선택한 후보, 채용 확인 기한을 확인해 가능한 발송 시각만 돌려준다. 상대의 응답 내용과 면접 장소를 메일에 넣지 않는다.
- `EmailDispatch`는 각 건마다 선점과 완료를 독립 트랜잭션으로 처리한다. 그 사이에 별도 실행기에서 동기 SMTP 접수를 확인한다. 가입·비밀번호 재설정용 인증 메일은 기존 실행기를 유지한다.
- 예외: 인증 링크의 토큰 원문은 DB에 해시만 저장하므로 다시 읽을 수 없다. 원문만 이벤트에 담아 넘기고, 이 이벤트는 메모리에서만 전달하며 어디에도 저장하지 않는다. 받는 주소와 만료 시각은 저장된 인증 요청에서 읽는다. 발송 요청이 실패하면 회원이 인증 메일을 다시 받는다.
- 커밋 뒤 작업은 커밋 뒤 실행 방식(`@TransactionalEventListener`의 `AFTER_COMMIT` 또는 Spring Modulith의 `@ApplicationModuleListener`)으로 받는다. `@ApplicationModuleListener`는 커밋 뒤에 별도 트랜잭션에서 비동기로 실행되므로 함께 성공해야 하는 처리에는 쓰지 않는다. 커밋 뒤 작업에서 DB를 고칠 때는 새 트랜잭션을 연다.
- Redis와 메일은 DB 트랜잭션과 함께 되돌려지지 않는다. 함께 되돌려지는 것처럼 코드를 쓰지 않는다.
- [Redis는 메모리 전용](infrastructure.md#5-데이터-보존과-복구)이다. 접근 장애는 503으로 처리하고, 정상 조회에서 로그인 기록이 없으면 재로그인을 요구한다.

**잠금** (대상과 이유는 [ERD 설명 3장](erd.md#잠금))

| 방식 | 대상 | 코드에서 |
| --- | --- | --- |
| 비관적 잠금 | `auth_identity`, `auth_challenge` | 이메일 인증과 재발송은 로그인 수단을 먼저 잠근다. 인증할 때는 해당 요청도 잠근 뒤 만료를 다시 확인한다. 한 주소에 발급한 링크가 여럿이어도 한 번만 성공한다 |
| 낙관적 잠금 | `account`, `academy`, `verification_case`, `abuse_report`, `job_request` | `row_version` 칸에 `@Version`. 충돌하면 나중 저장을 거절한다 |
| 학원 삭제와 구인 초안 저장이 겹칠 때 | `academy` | 초안 저장은 소유 학원에 읽기 잠금을, 학원 삭제는 삭제 가능 여부를 검사하기 전에 해당 학원에 쓰기 잠금을 건다. 먼저 진행한 쪽이 끝나면 뒤 요청은 학원과 공고 존재 여부를 다시 확인한다 |
| 비관적 잠금 | `match_case`, `notification_delivery`, `instructor_profile` | 처리 전에 줄을 잠근다. 매칭은 `match_case`를 잠근 뒤 그 안의 회차·면접·동의를 고친다. 추천 저장과 학원 제외 등록은 그 강사의 `instructor_profile` 줄을 먼저 잠가 둘이 겹치지 않게 한다. `matching`은 `instructor`의 `api`를 통해 잠근다 |

**주의할 동작**

- Hibernate는 한 번에 저장할 때 새 줄 추가(INSERT)를 기존 줄 수정(UPDATE)보다 먼저 보낸다. "열린 회차는 매칭당 하나" 같은 조건부 고유 제약이 있는 곳(회차 교체, 공개 동의, 면접 후보 교체)에서는 기존 줄을 닫는 수정을 먼저 DB에 보낸 뒤 새 줄을 추가한다.
- 정기 작업은 한 번에 하나만 실행한다.
- 정기 작업이 늦게 돌아도 결과가 같아야 한다. 응답 기한이나 모집 마감은 요청을 처리하는 코드에서도 직접 검사한다.
- 미리보기와 동의 제출, 동의 상태 확인, 상대 원문 열람과 장소 변경은 양측 계정(ID 순) → 승인 학원의 정보 버전을 공유 잠금으로 고정한 뒤 강사 프로필 → 매칭을 잠근다. 원본 정보 저장과 동의 종료의 잠금 순서와 맞춘다. 현재 일정의 후보, 양측 확인과 정보 버전을 다시 대조한다.
- [중요 조건 변경](condition-api.md)은 공고 또는 강사 프로필을 잠근 뒤 영향 대상을 매칭 ID 순으로 잠근다. 최초 추천 저장은 공고 공유 잠금 → 강사 프로필 → 기존 매칭 순서다. 공고 조건 저장과 신규 추천이 엇갈려 오래된 추천이 추가되는 일을 막고, 같은 공고의 서로 다른 추천은 함께 처리한다.
- 여러 매칭을 처리할 때는 ID 순으로 잠근다. 공고도 갱신하는 채용 기록은 공고를 먼저 잠근다. 강사 프로필 줄은 `match_case`보다 먼저 잠근다. 매칭 안에서는 `match_case` → 회차·면접 → 동의 순으로 처리한다. 기한 작업과 운영자 결정도 같은 매칭 잠금 아래에서 처리 가능 상태를 재확인한다.
- 정지 확인에서 회원 상태를 `ACTIVE`로 고칠 때는 낙관적 잠금 충돌을 오류로 처리하지 않는다. 아직 `SUSPENDED`일 때만 고치고, 다른 요청이 먼저 고쳤으면 그대로 진행한다.

### 운영자 후보 비교와 직접 추천

- 익명 후보 번호는 Redis에 운영자·공고별로 15분만 둔다. 번호는 조회 대상을 가리키며 추천 자격은 저장 시점에 따로 확인한다.
- 동일 운영자와 요청 번호에 트랜잭션 자문 잠금을 걸고 이전 전송 이력을 먼저 확인한다. 최초 전송은 자동 추천과 같은 공고 → 강사 프로필 → 매칭 순서로 잠근다. 인원 기준만 제외한다.
- 회차와 양쪽 알림, 운영자 전용 전송 이력, 감사 기록을 한 트랜잭션에 남긴다. 재시도는 저장한 회차의 결과를 그대로 돌려준다.

### 자동 추천과 정기 작업

- `RecommendationBatch`는 10분마다 PostgreSQL 트랜잭션 자문 잠금으로 정기 실행을 한 서버로 제한한다. 모집 시작·재개와 공고 중요 조건 변경은 해당 공고만, 구직 시작과 강사 희망 조건 변경은 모집 중인 공고의 빈자리를 확인한다. 커밋 뒤 별도 작업자 한 개에 요청을 넣고, 실패나 대기열 초과 시 다음 정기 실행에서 보완한다.
- 강사 100명씩 자격과 조건을 대조해 전체 후보 중 빈자리만큼만 우선순위 큐에 보관한다. `RecommendOne`은 선택된 강사마다 새 트랜잭션을 열고 강사 프로필과 기존 매칭 순으로 잠근 뒤 상태·버전·마감·빈자리를 재확인한다. 공고 인원은 느슨한 상한이고 동일 조합과 열린 회차의 중복은 고유 제약으로 막는다.
- `MatchCase`가 회차를 생성하며 `MatchMapper`가 매칭·회차 엔티티와 익명 조건 사본을 변환한다. 진행 이력은 추가만 한다. 서비스 알림과 채널별 전달 상태까지 함께 저장한다. 학원 제외 등록 또는 학원 식별 정보 변경으로 대기 중 추천을 닫을 때 실제 사유는 운영자 이력에만 남긴다.
- `InterviewDeadlineSweep`은 응답 기한 점검과 같은 주기(기본 1분)로 별도 실행한다. 현재 회차의 마지막 후보 시작 시각이 지난 조율 건만 찾고, 매칭 잠금 뒤 회차와 진행 자격을 재검사한다. 한 건씩 만료 이력과 원장 알림을 함께 저장한다. 같은 점검에서 결정 전으로 보고한 지 기본 3일이 지난 건을 다시 잠그고 여전히 미결이면 한 번만 원장에게 알린다. 채용 보고 이후 기한에 도달한 무응답 건은 원래 기한으로 확정한다. 강사 응답과 조회에서도 같은 기한을 사용한다. 실패한 건은 다음 점검에서 다시 시도한다.
- 현재 공고 조건 편집은 초안에 한정된다. 모집 중 공고 조건 편집은 후속 단계에서 연결한다. 면접 후 결과 대기 상태는 `hiring_outcome`이 채워지는 시점부터 추천 수에서 뺀다.

### 추천 응답 기한 점검

- `baton.matching.enabled`로 추천과 [기한 점검](sequence/04-matching/03-response-expiry.md)을 함께 켜고 끈다. 추천은 기본 10분, 기한 점검은 기본 1분 간격으로 실행한다. 각 작업이 끝난 때부터 `baton.matching.delay=PT10M`, `baton.matching.deadline-delay=PT1M`만큼 기다린다.
- `ResponseDeadlineSweep`은 추천과 별도의 PostgreSQL 트랜잭션 자문 잠금을 사용한다. 작업을 시작할 때 기한까지 하루 이하가 남았거나 기한이 지난 열린 회차를 기한과 회차 ID 순으로 100건씩 읽는다. 안내 여부는 알림 모듈에서 묶어서 확인한다. 이미 안내한 회차도 만료 대상에 포함한다.
- `RecommendationResponses.checkDeadline`은 회차별 새 트랜잭션에서 매칭을 잠그고 최신 회차와 상태를 다시 확인한다. 응답 기간이 24시간을 넘는 추천만 기한 하루 전부터 미응답자에게 한 번씩 안내한다. 한 회차의 안내는 함께 저장하고 사건 키와 수신자의 고유 제약으로 중복을 막는다. 응답·종료 시 남은 발송 대기는 해당 수신자·회차에 한해 취소한다.
- 무응답이면 요청 처리와 같은 규칙으로 회차·매칭을 원래 기한에 종료하고 진행 이력과 양측 알림을 함께 기록한다. 저장 실패 시 그 회차만 되돌려 다음 실행에서 재시도한다. 빈자리 보충은 종료가 커밋된 뒤에만 시도한다.

### 모집 마감 정기 작업

- `JobDeadlineScheduler`가 [모집 마감 처리](sequence/03-jobs/04b-job-auto-pause.md)를 호출한다. 실행이 끝나면 다음 주기까지 기다린다. 기본 간격은 `baton.job.auto-pause.delay=PT1M`이다. 일반 테스트는 `baton.job.auto-pause.enabled=false`로 끄고 실제 정기 실행 테스트에서만 켠다.
- `JobDeadlineSweep`은 PostgreSQL의 `pg_try_advisory_xact_lock`으로 같은 작업의 중복 실행을 막는다. 잠금을 얻지 못하면 즉시 건너뛰고 트랜잭션이 끝나면 잠금이 풀린다. 실행 시작 시각까지 마감된 공고를 마감 시각·ID 순으로 100건씩 읽는다. 이미 처리한 공고가 목록에서 빠져도 다음 공고를 놓치지 않도록 마지막 두 값을 기준으로 다음 페이지를 찾는다.
- `JobAutoPause`는 공고 한 건마다 새 트랜잭션을 연다. 실행 중 잠금 유지용과 공고 처리용 DB 연결이 한 개씩 필요하다. 상태 변경 직전에 학원·모집 상태·마감·행 버전을 SQL 조건으로 재확인하고 갱신에 성공할 때만 행 버전을 올린다.
- 자동 중지·`AUTO_PAUSED` 이력·`JOB_AUTO_PAUSED` 알림은 함께 저장한다. 중복 방지 키에 이력 ID를 넣어 같은 공고의 다음 마감도 알릴 수 있다. 실패한 공고는 되돌리고 다음 실행에서 다시 확인한다. 이 알림의 외부 채널은 아직 발송 대기를 만들지 않는다.

## 8. DB, 테스트, 자동 검사

**Flyway** (테이블을 만들고 바꾸는 스크립트를 순서대로 관리하는 도구)

- 위치: `src/main/resources/db/migration/<기능>/`. 기능을 구현할 때 그 기능의 테이블을 만든다.
- 파일 이름: `V<연월일시분초>__<설명>.sql`. 예: `V20261220103000__create_account.sql`
- 이미 적용된 스크립트는 고치지 않는다. 바꿀 것이 있으면 새 스크립트를 추가한다.
- JPA 설정은 `ddl-auto=validate`다. 엔티티와 테이블이 다르면 시작할 때 실패한다.
- 테이블과 제약은 [ERD 설명](erd.md)을 따른다. 5장의 제약 목록은 ERDCloud의 SQL 내보내기로 만들어지지 않으므로 직접 적는다. `btree_gist` 확장이 필요하다.

**테스트**

| 대상 | 방법 |
| --- | --- |
| 도메인 규칙 | DB 없이 단위 테스트 |
| 저장소, 조회, 제약, 잠금 | Testcontainers로 띄운 실제 PostgreSQL. PostgreSQL 전용 기능을 쓰므로 H2로 대신하지 않는다 |
| 모듈 경계 | Spring Modulith 검사 (허용하지 않은 의존, 순환 의존) |
| 계층 규칙 | ArchUnit 검사 |

**ArchUnit 규칙 세 가지**

| 규칙 | 이유 |
| --- | --- |
| `domain`은 Spring과 JPA에 의존하지 않는다 | 규칙을 DB 없이 테스트하고 저장 방식에 끌려가지 않게 |
| JPA 엔티티는 다른 모듈의 엔티티를 가리키지 않는다 | 한 모듈의 테이블 변경이 다른 모듈을 깨지 않게 |
| `web`과 `infrastructure`는 안쪽(`application`, `domain`)으로만 의존한다 | 규칙이 화면이나 DB 코드에 의존하지 않게 |

검사는 `./gradlew build`에 포함하고 GitHub Actions에서 실행한다. 주석과 승인 절차는 [AGENTS.md](../AGENTS.md)를 따른다.

## 9. 아직 정하지 않은 것

아래는 임의로 정하지 않는다. 해당 코드를 쓰기 전에 사용자에게 묻는다.

- 다른 모듈의 데이터를 함께 조회(JOIN)해야 할 때의 방법
- 모집 마감·자동 추천·추천 응답 기한 점검을 제외한 정기 작업을 한 번에 하나만 실행하게 하는 방법
- 운영자 기능의 코드를 둘 위치 (각 모듈 안 또는 별도 패키지)
- 테이블별 구성의 무게(4장). 확정한 테이블은 4장에 적는다
- 로그인·인증 메일 재발송 외의 요청 횟수 제한, 개인정보 보관·삭제 기간
- 기능별 미정 사항: [기능 요구사항 12장](functional-requirements.md#12-미정-사항)
