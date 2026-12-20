# 바톤 인프라 설계와 운영 기준

2026-12-20 기준 · 서울 EC2를 구축하고 두 앱의 자동 배포를 구성했다. DNS 위임과 EC2 HTTPS를 위한 코드와 로컬 검사를 준비했다. 운영 DNS·인증서 전환과 실제 웹 이전, 부하 시험과 복구 훈련은 별도로 확인한다.

Docker, AWS, DNS, 배포, 백업을 변경하거나 앱의 포트·인증·저장 방식을 바꿀 때 읽는다. **확정한 설계**, **시험할 초깃값**, **실제로 적용된 상태**를 구분한다. 이전 구성도에서 후보로 표시한 기술의 채택 여부는 이 문서를 기준으로 판단한다.

[파일 위치](#2-파일을-두는-곳과-실행-환경) · [데이터 복구](#5-데이터-보존과-복구) · [배포와 롤백](#7-github-actions-배포와-롤백) · [DNS 이전](#8-route-53과-웹-서비스-이전) · [구축 순서](#10-구축-순서와-완료-기준) · [시험할 값](#11-시험할-값과-이후-도입-범위)

## 1. 작업 전에 지킬 규칙

1. [작업 지침](../AGENTS.md)을 따른다. 대상 저장소의 실제 파일과 설정을 확인하고, 코드나 배포 설정을 작성하기 전에 목적·대상 파일·변경 방법을 설명해 승인을 받는다. 설계 합의만으로 운영 리소스나 DNS를 변경하지 않는다.
2. 웹을 먼저 출시한다. 모바일 앱도 같은 Spring Boot API를 쓴다. 공개 요청은 Nginx로만 받는다.
3. 프런트엔드와 백엔드는 각각 배포한다. 앱 하나를 교체할 때 다른 앱, PostgreSQL, Redis를 재시작하지 않는다.
4. PostgreSQL 데이터는 EBS에, 복구 자료는 S3에 둔다. Redis는 메모리만 사용한다. 실제 회원을 받기 전에 별도 환경에서 시점 복구를 검증한다.
5. 바톤은 학원과 강사가 서로의 신원을 숨기고 조건을 확인하는 서비스다. 사용자별 응답은 공유 캐시에 넣지 않고, 비공개 정보와 인증값은 로그·알림에 남기지 않는다.
6. 작업 결과에는 변경한 범위, 실행한 검사와 결과, 확인하지 못한 항목과 이유를 적는다. 배포 결과는 실제 서비스 응답까지 확인한 뒤 판단한다.

## 2. 파일을 두는 곳과 실행 환경

공통 인프라는 백엔드 저장소의 `infra/`에서 관리한다. 별도 인프라 저장소는 만들지 않는다. 아래 세부 파일명은 배치 예시다. 기존 파일이 있으면 먼저 내용을 확인한다.

| 작업 | 저장소 | 위치 |
| --- | --- | --- |
| Spring Boot 이미지와 CI/CD | `baton-26/baton-backend` (로컬 `baton-back`) | `Dockerfile`, `.dockerignore`, `.github/workflows/` |
| Next.js 이미지와 CI/CD | `baton-26/baton-frontend` (로컬 `baton-front`) | 해당 저장소의 `Dockerfile`, `.dockerignore`, `.github/workflows/` |
| AWS 리소스와 환경별 설정 | 백엔드 | `infra/terraform/` |
| Docker Compose | 백엔드 | `infra/docker/` 아래 `compose.data.yml`, `compose.app.yml`, `compose.local.yml` |
| 프록시, 배포, 롤백, 백업 | 백엔드 | `infra/nginx/nginx.conf`, `infra/scripts/` |

- **로컬**에서는 Compose로 PostgreSQL과 Redis를 실행한다. Spring Boot는 IntelliJ에서, Next.js는 `npm run dev`로 실행한다. 통합 확인이 필요할 때는 다섯 컨테이너를 함께 띄운다.
- **운영**에서는 앱용 Compose에 Nginx·Next.js·Spring Boot를, 데이터용 Compose에 PostgreSQL·Redis를 둔다. 두 프로젝트 사이에 필요한 내부 통신만 허용한다. 서비스마다 상태 검사와 재시작 정책을 두고 Docker 로그를 순환 보관한다.
- **백엔드**는 Java 21과 Spring MVC 기반의 Spring Boot 프로그램 하나다. Gradle 싱글 모듈과 모듈러 모놀리식 구조는 [아키텍처](architecture.md), 의존성 버전은 [빌드 설정](../build.gradle)을 따른다.
- **프런트엔드**는 Next.js 16 App Router와 React 19를 사용한다. SSR을 위해 Node.js 서버를 컨테이너로 실행한다. 프런트엔드 작업 전 해당 저장소의 `AGENTS.md`, `package.json`, `package-lock.json`을 확인한다.

## 3. AWS 네트워크와 요청 경로

서울 리전(`ap-northeast-2`)에 전용 VPC를 만든다. 퍼블릭 서브넷의 라우팅 테이블을 인터넷 게이트웨이에 연결하고 Ubuntu LTS 기반 EC2 한 대에 Elastic IP를 연결한다. 한 대의 장애가 웹·API·DB에 함께 영향을 주므로 서버 재구성과 데이터 복구를 함께 시험한다.

```text
DNS 조회  클라이언트 → DNS 리졸버 → Route 53에서 baton26.kr의 IP 확인
HTTPS     클라이언트 → Elastic IP → EC2의 Nginx
                                  ├─ /api/* → Spring Boot → PostgreSQL, Redis
                                  └─ 그 외  → Next.js
```

| 대상 | 포트 | 접근 범위 |
| --- | --- | --- |
| Nginx | `443`, 필요 시 `80` | 외부 HTTPS를 받는다. HTTP를 열면 HTTPS로 이동시킨다 |
| Next.js, Spring Boot | `3000`, `8080` | 운영 Docker 네트워크 내부에서만 연결한다 |
| PostgreSQL, Redis | `5432`, `6379` | 백엔드에서 내부망으로 연결한다. 운영 호스트에 포트를 공개하지 않는다 |
| 서버 관리 | `22` 비공개 | AWS Systems Manager(SSM)의 Session Manager로 접속하고 Run Command로 배포한다 |

- 보안 그룹과 Docker 포트 공개 설정을 함께 확인한다. 외부에서 직접 접속할 수 있는 컨테이너는 Nginx 하나다.
- 웹과 API는 같은 출처를 쓴다. 별도 `api.baton26.kr`을 만들지 않는다. Nginx는 `/api/` 접두어를 보존한다. 백엔드가 받는 경로는 [API 규칙](convention/api-convention.md)의 `/api/v1/…`이다.
- 기본 주소와 `www` 모두 Route 53의 DNS-01 검증으로 Let's Encrypt 인증서를 발급한다. 자동 갱신 후 Nginx가 새 인증서를 사용하는지 확인한다. 컨테이너 교체 후에도 Nginx가 새 내부 주소로 요청을 보내는지 시험한다.

## 4. Terraform과 운영 권한

- Terraform으로 네트워크, EC2·EBS·Elastic IP, ECR, IAM, S3, Route 53, 모니터링·알림 리소스를 관리한다. 기존 리소스와 관리 주체부터 확인한다. DNS 이전에 사용한 호스팅 영역을 서버 구축 때 다시 만들지 않는다.
- 환경별 변수와 상태를 분리한다. 원격 상태 저장소의 접근 권한, 암호화와 동시 변경 잠금을 설계한다. `terraform fmt -check`, `terraform validate`, 대상 환경의 `terraform plan`으로 변경을 검토한다. 데이터 볼륨·백업·DNS의 삭제 또는 교체가 예상과 다르면 적용 전에 원인을 확인한다.
- GitHub Actions는 OIDC로 AWS IAM 역할을 사용한다. 배포 역할은 원본 저장소와 `release` 브랜치로 제한한다. EC2와 배포 작업에는 각각 필요한 권한만 준다. 장기 AWS 키를 CI에 저장하지 않는다.
- DB 비밀번호, JWT 서명 개인 키, 소셜 로그인 비밀값, 외부 API 키와 Discord 웹훅은 SSM Parameter Store의 `SecureString`으로 관리한다. 실행할 때 필요한 주체만 읽는다. Git, 이미지, `NEXT_PUBLIC_*`, Terraform 상태, 배포 명령과 로그에 원문을 넣지 않는다.

## 5. 데이터 보존과 복구

| 저장 위치 | 용도 | 지킬 조건 |
| --- | --- | --- |
| 루트 EBS | Ubuntu, Docker, 앱 파일과 이미지 | 암호화한 gp3를 쓴다. 이미지와 로그의 디스크 사용량을 관리한다 |
| 데이터 EBS | PostgreSQL 데이터 디렉터리 `/data/postgres` | 암호화한 gp3를 쓰고 EC2 종료 시에도 보존한다. 부팅 시 `/data`에 자동 마운트한다 |
| 비공개 S3 | PostgreSQL 물리 기본 백업과 연속 보관한 WAL(변경 기록) | 공개 접근을 차단하고 백업을 암호화한다. 백업 실패와 WAL 누락을 감시한다 |

**DB 시작 조건**은 지정한 데이터 볼륨이 `/data`에 실제로 마운트된 상태다. 디렉터리 존재만으로 판단하면 루트 디스크에 빈 DB가 초기화될 수 있다. 마운트에 실패하면 DB 시작을 막는다. 재부팅과 컨테이너 재생성 후에도 기존 데이터가 보이는지 검사한다.

- **PostgreSQL 18** 한 곳에서 조회와 변경을 처리한다. 호환성을 확인한 패치 버전을 개발·테스트·운영에 동일하게 고정한다. 스키마 변경은 `src/main/resources/db/migration/<기능>/`의 새 Flyway 스크립트로만 한다. JPA는 `ddl-auto=validate`로 검사한다. [ERD의 제약](erd.md)과 `btree_gist` 확장을 실제 PostgreSQL에서 확인한다.
- **Redis는 메모리만 사용한다.** 로그인 기록·요청 횟수·소셜 로그인 임시 정보는 재시작하면 사라진다. AOF와 자동 RDB 스냅샷을 모두 끈다. 영속 볼륨을 연결하지 않고 S3 백업과 복구 대상에서도 제외한다. 로그아웃이나 토큰 교체 이전의 기록이 장애 복구로 되살아나는 것을 막기 위한 선택이다. 모바일 도입 시 다시 검토한다.
- **PostgreSQL 복구 시** 회원의 접속을 열기 전에 Redis의 기존 인증 기록을 비운다. 복구 시점 이후의 탈퇴·차단·채용 이의·공개 동의 종료와 이미 발송된 알림을 대조하고, 확인 전에는 개인정보 열람과 메일 재전송을 막는다.
- **복구 검증**은 개발 중 덤프 확인에서 시작한다. 회원을 받기 전에는 S3의 기본 백업과 WAL로 격리된 DB를 지정 시점까지 복원한다(PITR). 그 시점 전후의 데이터를 대조하고 실제 데이터 손실 구간과 복구 소요 시간을 측정한다. 운영 중에도 정기적으로 반복한다.

**7-1단계**에서 [백업 전용 S3와 권한](../infra/terraform/backup/README.md), [설치·실패 대응·격리 복원 절차](../infra/scripts/backup/README.md)를 마련했다. 로컬의 일회용 PostgreSQL 18과 S3 호환 저장소에서 원본 제거 후 덤프와 시점 복구를 확인했다. 운영 S3 적용, DB 재시작, 실제 저장소에서의 복구 훈련은 별도다. 자동 실행 일정과 보관 기간은 운영 측정 후 결정한다.

### Redis 장애와 재시작 검증

| 상황 | 기대 동작 |
| --- | --- |
| 앱만 배포하거나 롤백 | Redis를 재시작하지 않는다. 유효한 기존 기기의 로그인과 요청 횟수가 유지된다 |
| Redis 일시 접근 실패 | 보호 요청·재발급을 거절한다. `503 SERVICE_UNAVAILABLE`로 응답하고 쿠키를 지우지 않는다. 연결 복구 뒤 기록이 유효하면 계속 이용한다 |
| Redis 또는 EC2 재시작 | 로그인 기록과 요청 횟수가 사라진다. 기록 조회에 성공했지만 해당 `sid`가 없으면 `401 AUTH_LOGIN_REQUIRED`로 재로그인을 안내한다. 기존 토큰으로 세션을 다시 만들지 않는다 |
| 재시작 직후 | 이전 access·refresh 토큰이 모두 거절되고 새 로그인은 가능해야 한다. 진행 중이던 소셜 인증은 다시 시작한다. 요청 횟수 초기화에 대비해 Nginx와 앱의 요청 제한 동작도 시험한다 |

## 6. 인증과 비공개 정보 보호

- 웹은 `HttpOnly`·`Secure`·`SameSite=Lax` 쿠키를 쓴다. 앱은 `Authorization` 헤더로 access 토큰을 보낸다. Spring Security에서 RS256 서명과 [기기별 로그인 상태](sequence/01-auth/05-session-request.md)를 검사한다.
- Redis 만료 설정은 [로그인 정책](sequence/01-auth/03-email-login.md)을 따른다. access 토큰은 10분, 로그인 기록은 웹 미사용 14일·최대 30일, 앱 미사용 30일·최대 90일이다. 웹에서 로그인 유지를 선택하지 않으면 최대 24시간이다.
- 토큰 재발급은 브라우저나 앱에서만 요청한다. Next.js의 SSR 중에는 재발급하지 않는다. [재발급 정책](sequence/01-auth/05b-token-refresh.md)에 따라 refresh 토큰 교체와 직전 토큰 중복 요청의 10초 유예를 확인한다.
- Nginx에서 신뢰할 수 있는 경로로 얻은 실제 IP를 기준으로 요청을 제한한다. 클라이언트가 임의로 보낸 전달 헤더를 신뢰하지 않는다. Spring Boot와 Redis에서는 로그인·이메일 인증 시도를 제한한다. 로그인은 비밀번호를 5번 연속 틀리면 15분 동안 잠그고, [인증 메일 재발송](sequence/01-auth/02b-email-verification-resend.md)은 로그인 이메일당 1분에 1번, 최근 24시간에 5번까지 받는다. AWS Shield Standard의 기본 보호와 함께 적용한다.
- 운영 배포 전 서울 SSM의 `/baton/prod/BATON_JWT_PRIVATE_KEY`에 RSA 2048비트 이상 PKCS#8 DER의 한 줄 Base64를 SecureString으로 준비한다. GitHub, Terraform이나 셸 이력에 키를 쓰지 않는다. EC2 역할의 해당 키 읽기 정책 반영과 배포 패키지 갱신을 먼저 확인한다. 서버는 값이 없으면 배포를 중단한다. 로컬과 테스트 프로필만 임시 키를 사용한다.
- 가입과 재설정 메일은 서울 SES SMTP에 STARTTLS로 연결한다. EC2 메타데이터의 홉 제한은 1로 유지한다. 별도 발신 자격은 `ses:SendRawEmail`을 도메인 자격 증명과 `ses:FromAddress` 조건으로 제한하고, 서울 SMTP용 사용자 이름과 암호를 각각 `/baton/prod/BATON_SES_USERNAME`, `/baton/prod/BATON_SES_PASSWORD`에 SecureString으로 둔다. 운영자 IAM 사용자 키를 사용하지 않는다. 교체 후 백엔드를 재배포하고 이전 발신 자격을 폐기한다.
- 메일은 기본 비활성이다. DKIM 인증, 샌드박스 수신 제한 확인, 웹의 인증 링크 처리, Terraform의 `enable_ses_smtp=true` 적용(서버의 모든 IPv4 목적지에 TCP 587 발신 허용, 기본 차단), 역할과 서버 패키지 적용 후 운영자가 `/opt/baton/enable-ses` 표시 파일을 만들고 백엔드를 배포한다. 발신 주소는 `no-reply@baton26.kr`이다. 수신 확인 전에는 실제 가입을 열지 않는다. 발송 실패 시 재요청하고, 발송 대기열에는 원문을 영구 저장하지 않는다.
- 신규 가입은 기본적으로 닫는다. 메일 설정과 별개로 [배포 절차](../infra/scripts/README.md#신규-가입-열기와-닫기)에 따라 `/opt/baton/enable-signup` 유무를 두 앱의 `BATON_SIGNUP_ENABLED`에 반영한다. 실제 가입 허용 여부는 백엔드가 판정한다. 파일만 바꿔서는 실행 중인 앱에 반영되지 않는다.
- **요청 제한 점검** · [HTTPS 프록시](../infra/scripts/https/nginx.conf)는 가입·로그인·이메일 인증·비밀번호 재설정 등의 POST 요청에 접속 IP별 한도를 공유한다. 평균 분당 30건, 순간 초과분은 15건까지 지연 없이 허용하고 그 이상은 `429`로 거절한다. 내부 HTTP 점검 경로와 가입 API 자체에는 최초 가입 전용 횟수 제한이 없다.
- 최초 가입의 첫 인증 메일은 재발송 횟수에 포함되지 않는다. 인증 메일 재발송과 비밀번호 재설정 메일 요청에는 이메일별로 각각 1분 1회, 최근 24시간 5회 제한이 적용된다.
- access 토큰의 서명 키는 6개월마다 직접 교체하고, 유출이 의심되면 즉시 교체한다.
- CSRF 방어는 Spring Security의 기본 CSRF 토큰 방식을 쓴다. 쿠키 로그인을 만들 때 켠다.
- 도메인과 프록시를 바꿀 때 쿠키 전달, CSRF 방어, CORS 허용 출처, 보안 헤더, 이메일 로그인과 [구글·카카오·네이버 콜백](sequence/01-auth/04-social-login.md)을 확인한다.
- Nginx와 Next.js에서 로그인·매칭·면접 응답을 사용자 간에 재사용하지 않는다. 두 계정으로 같은 경로를 요청해 [정보 공개 조건](project-overview.md)이 지켜지는지 검사한다. 요청 로그와 오류에 쿠키, 토큰, 이름, 연락처, 주소, 사업자등록번호를 남기지 않는다. PostgreSQL 드라이버는 오류 문구에 저장하려던 값을 붙이지 않게 설정한다(`logServerErrorDetail=false`).

## 7. GitHub Actions 배포와 롤백

[협업 컨벤션](convention/collaboration-convention.md)에 따라 이슈와 개인 fork의 작업 브랜치를 연결한다. 필수 CI를 통과한 개발 PR은 원본 `develop`에 Squash and merge로, 원본 `develop`에서 `release`로 보내는 배포 PR은 Create a merge commit으로 병합한다.

1. **빌드** · 각 원본 저장소의 `release`에 반영된 `push`로 CD를 시작한다. Actions가 해당 앱의 이미지를 빌드해 앱별 ECR 저장소에 커밋 SHA 태그로 올린다. 같은 태그를 덮어쓰지 않는다. EC2에서 앱을 빌드하지 않는다.
2. **배포 잠금** · SSM으로 EC2의 공통 배포 스크립트를 실행한다. 두 저장소가 같은 서버를 쓰므로 서버에서 하나의 잠금을 공유한다. 교체부터 검증과 실패 시 복구까지 잠금을 유지한다.
3. **교체** · 서비스별 현재 버전과 직전 정상 버전을 기록한다. 대상 이미지만 내려받고 프런트엔드 변경이면 Next.js, 백엔드 변경이면 Spring Boot만 교체한다. 앱 배포로 데이터용 Compose를 중단하거나 볼륨을 삭제하지 않는다.
4. **판정** · SSM 명령의 최종 종료 상태, 대상 컨테이너의 이미지 버전과 상태 검사, Nginx를 거친 실제 웹·API 응답을 확인한다. 모두 통과한 버전만 정상 버전으로 기록한다.
5. **실패** · 새 버전이 검증에 실패하면 해당 앱만 직전 정상 이미지로 자동 복귀시키고 응답을 다시 확인한다. 복구에 성공해도 해당 CD는 실패로 남긴다. 이전 이미지가 없거나 복구가 실패하면 운영자에게 알린다.

이미지 롤백 시 DB는 자동으로 되돌리지 않는다. Flyway 변경은 이전 앱도 동작하도록 먼저 확장하고, 이전 버전이 쓰는 열이나 제약은 호환성이 확인된 후 별도 배포에서 정리한다. 단일 EC2의 이 배포 방식은 무중단을 보장하지 않는다.

## 8. Route 53과 웹 서비스 이전

구매한 `baton26.kr`과 기존 등록기관의 갱신 계약을 유지한다. DNS 관리는 Amazon Route 53으로 옮긴다. **네임서버 변경과 웹 서비스 전환은 따로 진행한다.**

2026-12-20에 확인한 네임서버는 가비아다. 기본 주소는 `www.baton26.kr`로 이동하고(308), `www`는 Vercel에서 응답했다(200). 작업 직전에 [전체 레코드 대조와 위임 절차](../infra/terraform/dns/README.md)에 따라 다시 확인한다.

### 1차 전환은 Vercel을 유지하고 DNS만 위임한다

1. 하위 도메인·메일·검증 레코드를 포함해 기존 영역을 백업한다. 기존 DNS 영역도 복귀할 수 있도록 보존한다.
2. Route 53 퍼블릭 호스팅 영역의 고유 NS·SOA를 유지하고 서비스 레코드를 복제한다. 새 네임서버를 직접 조회해 기존 응답과 비교한다.
3. TTL과 DNSSEC·DS 상태를 확인한 뒤 등록기관에서 네임서버를 변경한다. 두 주소에서 Vercel 접속을 확인한다. 위임에 문제가 생기면 이전 네임서버와 DNSSEC 구성을 기준으로 복귀한다.

### 웹 전환 전 EC2 내부에서 HTTPS를 검증한다

[인증서 발급 및 복귀 절차](../infra/scripts/https/README.md)에 따라 Certbot DNS-01과 전용 systemd 타이머를 사용한다. 기존 배포용 HTTP와 추가 HTTPS 포트는 호스트 내부로 제한한다. Google 검색 인증과 로그인 상태, 인증서 교체 및 복귀를 확인한다. 실제 메일 수신과 복구 훈련을 완료하기 전에는 가입을 공개하지 않는다.

### 2차 전환은 웹 요청을 EC2로 보낸다

1. 새 서버에서 두 주소의 TLS, 웹, API, 로그인, 배포 롤백을 먼저 시험한다. 기존 308 응답을 캐시한 브라우저에서 반대 방향의 이동이 반복되지 않는지 확인한다.
2. 기본 주소의 A 레코드를 Elastic IP로 바꾸고 `www`도 같은 서비스로 연결한다. 기존 AAAA 등 충돌할 레코드를 확인한다.
3. 두 주소의 응답과 오류율을 확인한다. 웹 전환에 문제가 생기면 직전 웹 레코드로 복귀한다. 서비스 안정화 후 Vercel을 정리한다.

실제 회원의 쓰기 요청이 시작된 뒤에는 이전 프런트엔드가 동일한 API와 데이터를 안전하게 사용할 수 있는지 먼저 확인한다. DNS 복귀, 앱 롤백, DB 복원은 각각 별도로 판단한다.

## 9. 모니터링과 알림

| 목적 | 전달 경로 | 확인할 동작 |
| --- | --- | --- |
| 운영 장애 | CloudWatch → SNS → Lambda → Discord 웹훅 | CloudWatch 경보를 SNS로 전달한다. Lambda가 Discord 형식으로 변환한다. 시험 경보가 실제 운영 채널에 도착하는지 확인한다 |
| 사용자 이메일 | Spring Boot → Amazon SES | 발신 도메인 인증과 운영 발송 권한을 확인한다. 이메일 인증, 비밀번호 재설정, 매칭·면접 알림을 시험한다 |
| 웹 출시 이후 모바일 푸시 | Spring Boot → Firebase Cloud Messaging(FCM) → Android·iOS | 앱 개발 때 추가한다. 발송량이 늘어 독립 확장이 필요할 때 SQS와 푸시용 Lambda를 검토한다 |

- CloudWatch에 CPU 사용률과 크레딧 잔량, 메모리, 디스크, 컨테이너 상태, Nginx·Spring Boot 로그, HTTP 5xx, API 응답 시간, 백업 성공·실패, WAL 보관 상태, 인증서 만료 정보를 수집한다. 호스트 지표와 로그 수집에는 CloudWatch Agent 등을 검토한다.
- 매칭·면접 업무 변경과 `notification`·`notification_delivery` 기록은 같은 트랜잭션에 둔다. 커밋 후에 메일을 보낸다. 거절·만료·회차 대체·채용 이의 이후 무효가 된 요청은 재시도 전에도 걸러 낸다. 일시적 발송 실패는 재시도하고 미열람은 재시도 사유에서 제외한다. [외부 알림 발송과 재시도](sequence/08-notifications/02-external-delivery.md)를 따른다.

## 10. 구축 순서와 완료 기준

| 단계 | 다음 단계로 넘어가기 전에 확인할 내용 |
| --- | --- |
| 1. 준비 | AWS 계정·IAM·예산 알림, Terraform 상태 관리, 두 원본 저장소의 `develop`·`release` 존재 여부와 보호 규칙, 필수 CI를 확인한다 |
| 2. 로컬 데이터 | `docker compose -f <대상 파일> config --quiet`로 설정을 검사하고 PostgreSQL·Redis 연결, Flyway 적용, 컨테이너 재생성 후 PostgreSQL 데이터가 유지되고 Redis 로그인 기록이 사라지는지 확인한다 |
| 3. 앱 컨테이너 | 백엔드는 `./gradlew build`, 프런트엔드는 `npm ci`, `npm run lint`, `npm run build`를 실행한다. 다섯 서비스를 띄워 `nginx -t`로 설정을 검사하고 웹·API 경로를 시험한다 |
| 4. AWS 기반 | Terraform 변경 내역을 검토한다. EC2의 SSM 접속, 외부 포트 제한, EBS 자동 마운트와 마운트 실패 시 DB 시작 차단을 시험한다 |
| 5. 앱 배포 | 두 앱의 독립 배포, 동시 배포 잠금, 장애 시 자동 롤백과 데이터 유지를 시험한다 |
| 6. DNS 위임과 HTTPS | Route 53에서 기존 웹과 메일 응답을 재현한다. Vercel을 유지하며 EC2 내부에서 TLS 갱신과 Nginx 반영, 웹·API 연결과 로그인 유지를 확인한다 |
| 7. 운영 검증 | 부하·보안 점검, S3에서 시점 복구, 서버 재구성, Redis 접근 장애 및 재시작, 장애 알림 도착, SES 발송과 재시도를 검증한다 |
| 8. 웹 전환 | 웹 레코드를 변경한 뒤 두 주소에서 HTTPS, 웹, API와 로그인을 다시 확인하고 오류율과 지연을 관찰한다 |

## 11. 시험할 값과 이후 도입 범위

**첫 부하 시험**은 EC2 `t3.medium` 1대(2 vCPU, 메모리 4GB), 루트 EBS gp3 20GB, 데이터 EBS gp3 30GB로 시작한다. 다섯 컨테이너를 함께 실행한 측정 결과로 최종 사양을 정한다.

| 정할 시점 | 아직 고정하지 않은 값과 방법 |
| --- | --- |
| Terraform 작성 전 | VPC·서브넷 CIDR, 모듈 분리, 원격 상태 저장소와 잠금 방식, IAM 세부 권한, Ubuntu LTS 세부 버전, 예상 월 비용 |
| 컨테이너와 인증 구현 전 | PostgreSQL 패치·Redis 버전, Compose 간 네트워크와 PostgreSQL 볼륨 연결, 로그인·인증 메일 재발송 외의 요청 제한 수치 |
| 웹 공개 전 | 인증서 만료 감시와 알림 기준, 배포 잠금 대기 시간, 상태 검사 경로와 제한 시간, 인증 요청 제한 수치 |
| 운영 전 시험 | 컨테이너별 CPU·메모리와 JVM 힙, 로그 순환·보관 기간, 경보 임계값, 허용 데이터 손실 시간(RPO)과 복구 목표 시간(RTO)에 따른 백업 주기·보관 기간 |

AWS에서 DNS와 운영 관리를 통합한다. Cloudflare DNS와 전체 프록시는 초기 범위에서 제외한다. CloudFront는 고도화 때 도입하고, AWS WAF는 보안 요구가 생길 때 검토한다. 가입 봇이나 인증 메일 남용이 발생하면 Turnstile 단독 적용을 검토할 수 있다.

초기에는 RDS, ElastiCache, ALB, 별도 프런트엔드 EC2, ECS, Kubernetes, MSA, 서비스별 DB나 메시지 브로커를 추가하지 않는다. 확장이 필요하면 측정한 병목, 장애 영향, 복구 시간과 비용을 근거로 변경을 제안한다.
