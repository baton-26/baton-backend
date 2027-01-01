# 바톤 앱 배포와 복귀

[백엔드 CD](../../.github/workflows/cd.yml)와 [프론트엔드 CD](https://github.com/baton-26/baton-frontend/blob/develop/.github/workflows/cd.yml)는 각 원본 저장소의 보호된 `release`에 반영된 커밋을 배포한다. 일반 개발 PR과 포크는 배포하지 않는다. 기본 점검 주소는 EC2의 `127.0.0.1:18080`이다. [EC2 내부 HTTPS와 인증서 적용](https/README.md)은 선택 단계다. 외부 포트와 웹 전환은 별도 관리한다.

## 1. 적용 전 확인

- [기반 구성](../terraform/README.md)과 [배포 권한 정의](../terraform/prod/deployment.tf)를 검토한다. 별도의 운영자가 [GitHub OIDC](https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-aws) 공급자 유무와 두 저장소의 `sub` 형식을 확인한다. 배포 역할은 조직과 저장소의 불변 ID가 들어간 `release` 주체만 허용한다. 사용자 지정 주체나 GitHub Environment를 쓰면 먼저 정확한 주체를 재검토한다.
- 같은 공급자가 있으면 새로 만들거나 임의로 변경하지 않는다. 관리 주체와 가져오기 여부를 정한 후 진행한다. 배포용 공급자 1개, 역할 2개, 인라인 정책 2개, 전용 SSM 문서 2개에 백엔드 [백업 조회 전용 역할과 정책](backup/release-check.md)을 각각 1개 추가한다. Terraform 계획에서 EC2 교체, 삭제 또는 예상 밖의 변경이 보이면 중단한다. 운영자가 승인된 계획을 적용한다.
- 각 GitHub 원본의 Actions **Variables**에 그 앱의 `deploy_role_arns` 출력값을 `BATON_DEPLOY_ROLE_ARN`으로, 같은 `instance_id`를 `BATON_INSTANCE_ID`로 등록한다. AWS 액세스 키나 DB 비밀번호를 넣지 않는다. SSM Agent는 [ENV_VAR 전달](https://docs.aws.amazon.com/systems-manager/latest/userguide/documents-syntax-data-elements-parameters.html)을 지원해야 한다.
- GitHub의 배포 역할에는 해당 앱의 ECR 게시, 전용 문서와 지정 EC2로의 명령 전송, 서울 리전 명령 결과 조회만 허용한다. [GetCommandInvocation](https://docs.aws.amazon.com/service-authorization/latest/reference/list_ssm.html)은 명령별 ARN으로 좁힐 수 없다. 다른 운영 명령도 출력에 비밀값을 남기지 않는다.

## 2. 첫 서버 준비

운영자가 임시 인증을 설정한 로컬 Bash에서 진행한다. AWS 계정과 최초 생성 대상을 따로 대조한다. 다음 명령은 **실제로 AWS를 변경**하므로 승인한 단계만 실행한다. GitHub Actions에는 이 작업 권한을 주지 않는다.

### 비밀번호 최초 등록

세 경로가 아직 없는지 확인한다. 다음 예시는 무작위 32바이트 값을 각기 다르게 만들고 기본 SSM 키로 암호화한다. 기존 값은 덮어쓰지 않는다. 일부만 성공했다면 누락된 이름만 별도로 처리한다. 기존 DB의 비밀번호 변경에는 별도 작업이 필요하다. AWS CLI 2.36.29에서 `--cli-input-json`이 표준 입력을 두 번 읽어 실패할 수 있으므로 값만 `--value`로 한 번 전달한다.

```bash
(
  set +x
  set -euo pipefail
  export AWS_REGION=ap-northeast-2 AWS_PAGER=""
  test "$(aws sts get-caller-identity --query Account --output text)" = "${BATON_ACCOUNT_ID:?}"
  for name in BATON_POSTGRES_ADMIN_PASSWORD BATON_DB_PASSWORD BATON_REDIS_PASSWORD; do
    # 전송 전에 길이와 형식을 확인하고 비밀값을 명령 인자에 넣지 않는다.
    baton_secret=$(openssl rand -hex 32)
    [[ "$baton_secret" =~ ^[0-9a-f]{64}$ ]] || exit 1
    printf '%s' "$baton_secret" |
      aws ssm put-parameter --name "/baton/prod/$name" --type SecureString \
        --tier Standard --no-overwrite --value file:///dev/stdin --query Version
    unset baton_secret
  done
)
```

### 설치 파일 전달

1. 최초 설치 시 서버의 `/data` 마운트와 빈 `/data/postgres`, 컨테이너가 없는 상태를 확인한다. 기존 서버는 데이터와 실행 중인 앱을 유지한다. EC2에 Python 3, jq, curl, flock과 [AWS CLI v2](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html)가 필요하다. Ubuntu에서 AWS CLI가 없으면 운영자가 SSM으로 `sudo snap install aws-cli --classic`을 실행하고 `/snap/bin/aws --version`을 확인한다. EC2 역할의 임시 자격 증명을 사용한다.
2. 검토한 백엔드 커밋의 저장소 루트에서 실행한다. `BATON_ACCOUNT_ID`, `BATON_INSTANCE_ID`, `BATON_VOLUME_ID`는 운영자가 확인한 계정 번호, EC2 ID와 **데이터** 볼륨 ID다. [패키지 생성](package-server.sh)은 Git에 기록된 허용 파일만 읽는다. 로컬 설정·상태·인증 정보는 전달하지 않는다. SSM 명령 ID를 보관하고 최종 결과가 Success인지 확인한다.

```bash
(
  set -euo pipefail
  export AWS_REGION=ap-northeast-2 AWS_PAGER=""
  test "$(aws sts get-caller-identity --query Account --output text)" = "${BATON_ACCOUNT_ID:?}"
  bash infra/scripts/package-server.sh "$BATON_ACCOUNT_ID" "${BATON_INSTANCE_ID:?}" "${BATON_VOLUME_ID:?}" |
    aws ssm send-command --instance-ids "$BATON_INSTANCE_ID" --document-name AWS-RunShellScript \
      --parameters file:///dev/stdin --query Command.CommandId --output text
)
```

3. [서버 준비](prepare.sh)는 인스턴스와 볼륨을 확인한 뒤 PostgreSQL·Redis·Nginx만 시작한다. 기존 [초기 SQL](../docker/init-local.sql)은 새 DB에서 앱 계정을 만든다. 설치 성공 시에만 `/opt/baton/current`를 전환한다. 중간에 실패했다면 기존 컨테이너와 데이터부터 점검한다. 데이터 폴더를 비우거나 초기화를 반복하지 않는다.
4. 이후 같은 절차는 Compose와 Nginx 설정이 일치할 때 배포 도구만 바꾼다. 앱 Compose 변경은 [#45 가입](https://github.com/baton-26/baton-backend/issues/45) → [#138 알림](https://github.com/baton-26/baton-backend/issues/138) → [#148 구글 로그인](https://github.com/baton-26/baton-backend/issues/148) → [#150 카카오 로그인](https://github.com/baton-26/baton-backend/issues/150) → [#152 네이버 로그인](https://github.com/baton-26/baton-backend/issues/152) 순서로 허용한다. [검사 함수](runtime.sh)는 변경 전후 파일의 SHA-256을 쌍으로 확인한다. 한 단계를 건너뛰거나 역방향 교체를 시도하면 중단한다. 서버 설정은 앱 이미지와 별도 관리한다. 기존 바인드 마운트가 참조하는 버전 디렉터리를 제거하지 않는다.
5. 배포 검사가 대조하는 응답을 바꾸는 앱 변경은 `release`에 반영하기 전에 이 절차로 배포 도구를 먼저 바꾼다. 서버의 배포 도구가 이전 검사를 쓰면 새 이미지가 검사에 실패해 직전 버전으로 복귀하고 CD가 실패한다.

## 3. 앱별 배포

아래는 현재 기본 배포 방식이다. [앱별 Blue-Green 전환](bluegreen/README.md)은 운영자가 정기 작업 인계를 준비하고 프록시를 이전한 서버에서만 사용한다. 설치 묶음은 로컬 `xz`와 서버 `tar -xJf`로 처리한다. 도구 설치나 PR 병합만으로 배포 방식이 바뀌지 않는다. 이전하면 기존 방식의 앱 교체를 차단한다. 백엔드는 이전 요청이 끝나면 비활성 컨테이너를 정리하고, 프론트는 직전 버전을 한 개까지 유지한다. 정리가 중단되면 [복구 절차](bluegreen/README.md#최초-이전과-복구-절차)를 따른다. 임시 EC2 비교 후 운영 적용을 결정한다.

1. 원본 `develop`에서 `release`로 PR을 만들고 필수 CI 성공 후 **Create a merge commit**으로 병합한다. 첫 배포는 백엔드 성공을 확인한 뒤 프론트엔드를 진행한다. 프론트엔드 병합 전 Vercel이 어느 브랜치를 운영에 반영하는지도 확인한다.
2. Actions가 `linux/amd64` 이미지를 SHA 태그로 게시한다. 이미 있는 태그는 재사용하고, 현재 release와 다른 SHA의 명령은 보내지 않는다. [앱 교체](deploy.sh)는 공통 잠금을 최대 360초 기다린다. 같은 네트워크에서 Nginx는 Docker DNS로 교체한 주소를 다시 찾는다.
3. 대상 앱의 이미지 ID와 태그, Docker 상태, Nginx 경유 응답을 검사한다. 프론트엔드는 홈과 정적 파일의 200, 백엔드는 컨테이너 내부 Actuator와 프록시의 Actuator 차단을 확인한다. 로그인 없이 읽는 업무 API가 없어 현재는 로그인하지 않은 요청의 401로 프록시 전달을 확인한다. 공통 오류 형식의 오류 코드(`AUTH_LOGIN_REQUIRED`)와 요청 경로(`instance`)를 대조한다. 복귀할 때도 같은 검사를 쓰므로 공통 오류 형식 이전 이미지의 Spring 기본 404도 받아들이며, 그 이미지로 복귀할 일이 없어지면 이 분기를 지운다. 업무 API 구현 후 실제 성공 응답 검사로 바꾼다.
4. 첫 정상 배포 후 양쪽 주소를 모두 점검한다. IAM, SecureString, ECR, SSM과 실제 EC2에서의 배포 검증은 로컬 시험과 구분한다.

### 운영 DB 마이그레이션 검증

**첫 적용 순서** · [#170](https://github.com/baton-26/baton-backend/issues/170)이 포함된 개발 커밋을 검토하고, 운영 승인 후 `release` 병합 전에 2장의 절차로 EC2 배포 도구를 갱신한다. 기존 앱과 DB는 그대로 둔다. `/opt/baton/current/scripts/migrations/verify.py` 설치와 배포 도구 버전을 확인한다. GitHub의 기존 백엔드 배포 역할과 `BatonDeploy-backend` 문서를 그대로 사용한다.

1. 배포 직전 [백업 검사](backup/release-check.md)를 통과하면 앱을 교체한다. 새 백엔드가 기동하고 프록시 검사를 통과한 뒤, 배포 잠금을 유지한 상태에서 [서버 검증기](migrations/verify.py)를 실행한다. 동일 커밋 재배포도 검사한다.
2. 실행 중인 컨테이너의 `/app/baton.jar`를 비공개 임시 폴더에 복사해 SQL 파일명만 읽고 삭제한다. JAR 크기만큼 임시 공간이 필요하다. PostgreSQL 컨테이너의 로컬 소켓과 `baton` 역할로 읽기 전용 트랜잭션에서 Flyway 이력과 인덱스를 조회한다. 회원 데이터는 조회하지 않는다.
3. 모든 버전과 SQL 파일명이 한 번씩 일치하고 전부 성공해야 한다. `progress_event`의 `operator_recommendation_request`는 고유성, 유효·사용 가능 상태, 키와 조건도 검사한다. 다른 인덱스까지 검증하려면 별도 기준을 추가한다. SQL 내용의 체크섬 검사는 기존 Flyway가 담당한다.
4. [Actions 결과 검사](migrations/report.py)는 해당 SSM 명령의 성공과 종료 코드 0을 확인한다. 결과가 한 건인지, 커밋 SHA와 전체 파일명 목록의 해시, 건수, 최신 버전, 인덱스 판정이 일치하는지 대조한다. **Release CD → Summary**에는 검사 결과만 표시한다.

| 상황 | 확인과 대응 |
| --- | --- |
| 서버에서 이력·인덱스 불일치, JAR 또는 DB 조회 실패 | 정상 버전 기록을 보류하고 기존 앱 복귀 절차를 실행한다. 직전 앱은 최신 DB를 그대로 사용하므로 새 버전의 이력 검사를 반복하지 않는다. 자동 DB 복원이나 Flyway 이력 수정은 하지 않는다. |
| SSM 결과 누락·중복, 시간 초과, 잘못된 SHA 또는 저장소와 JAR 불일치 | CD를 실패 처리한다. 서버 교체가 완료됐을 수도 있다. SSM 명령의 최종 상태, 실행 중인 이미지와 정상 버전 파일, 설치된 검사 도구를 먼저 대조한다. |
| 재검사 | 원인을 해결하고 기존 명령의 종료와 최신 `release` SHA를 확인한다. 승인 후 해당 실행에서 **Re-run all jobs**를 선택하면 백업 검사와 앱 배포도 다시 실행된다. |

### 신규 가입 열기와 닫기

운영 기본값은 **닫힘**이다. 운영자가 관리하는 `/opt/baton/enable-signup` 일반 파일이 있으면 `true`, 없거나 심볼릭 링크면 `false`다. 파일 내용은 읽지 않는다. `enable-ses`와는 독립적이다. 운영자만 배포 잠금(`/opt/baton/deploy.lock`)을 잡고 표시 파일을 변경한다. 파일 변경 후에는 잠금을 풀고 두 앱의 배포가 끝날 때까지 표시 파일을 유지한다.

1. **최초 적용** · 외부에 API를 공개하기 전에 표시 파일이 없는 상태로 2장의 설치 절차를 진행한다. 서버 묶음만 바꿔서는 실행 중인 앱에 반영되지 않는다. 가입 차단을 지원하는 백엔드를 먼저 배포한 뒤 해당 설정을 읽는 프론트엔드를 배포한다. 두 앱의 이전 정상 버전도 이 설정을 지원하는지 확인한다.
2. **열기** · 실제 메일 수신과 링크 처리, HTTPS, 복구 시험과 요청 제한을 확인한 뒤 표시 파일을 만든다. 백엔드에 먼저 반영하고 성공한 뒤 프론트엔드에 반영한다. 두 배포 사이에는 API만 열릴 수 있다.
3. **닫기** · 표시 파일을 제거하고 먼저 백엔드의 차단을 확인한 뒤 프론트엔드를 반영한다. 이미 떠 있는 가입 화면에서 제출해도 API가 거절한다. 기존 회원의 로그인과 이메일 인증은 계속 동작한다.
4. **재적용** · 앱별 전용 SSM 문서에 해당 앱의 검증된 현재 SHA를 지정해도 된다. Compose가 변경된 설정으로 해당 컨테이너를 다시 만든다. 단순 재시작으로는 값이 바뀌지 않는다. 이미지 다운로드나 앱 교체에 실패하면 기존 설정이 남을 수 있으므로 두 앱을 직접 확인한다.

| 확인 대상 | 닫힘 | 열림 |
| --- | --- | --- |
| 두 앱의 `BATON_SIGNUP_ENABLED` | `false` | `true` |
| 비로그인 상태의 `/auth?mode=signup` | 가입 버튼 비활성화 | 가입 버튼 활성화 |
| [배포 검사](deploy.sh)의 `probe_signup` | `403 ACCOUNT_SIGNUP_DISABLED` | `400 REQUEST_INVALID` 및 이메일 형식 오류 |

배포 검사는 저장할 수 없는 잘못된 이메일, 빈 비밀번호와 비어 있는 약관 목록을 사용한다. 활성 상태의 실제 가입 성공 응답은 `201`이다. 화면과 API가 다르면 백엔드의 실제 응답을 우선 확인하고 누락된 앱의 배포를 다시 실행한다. 컨테이너 환경 전체를 출력하지 않는다.

가입 중단 직전에 열어 둔 탭을 제출하면 API가 `ACCOUNT_SIGNUP_DISABLED`로 거절한다. 프론트엔드 #85의 해당 화면은 이때 공통 오류 문구를 보여 준다. 새로고침한 가입 화면에서는 중단 안내와 비활성 버튼을 확인한다.

### 구글 로그인 운영

구글 로그인과 회원가입 허용 여부를 따로 관리한다. 운영 서버 설치와 활성화에는 별도 승인이 필요하다.

1. **준비** · 서울 SSM의 `/baton/prod/BATON_GOOGLE_CLIENT_ID`, `/baton/prod/BATON_GOOGLE_CLIENT_SECRET`을 각각 SecureString으로 준비한다. [EC2 역할](../terraform/prod/iam.tf)의 `allow_google_login_parameters`는 기본 `false`다. 활성화 전 `true`로 변경한 계획에서 두 경로의 개별 조회 외에 의도하지 않은 변경이 없는지 확인하고 승인 후 적용한다.
2. **설치** · 2장의 절차로 서버 도구를 설치한다. 표시 파일 없이 백엔드를 배포하고 구글 로그인 비활성 응답과 기존 이메일 로그인을 확인한다. 실제 복귀 주소와 웹 화면 연동을 점검한다.
3. **활성화** · 운영자가 공통 배포 잠금을 잡고 `/opt/baton/enable-google-login` 일반 파일을 만든 뒤 잠금을 풀고 백엔드를 다시 배포한다. 백엔드 배포에서만 두 값을 조회한다. 심볼릭 링크, 조회 실패, 다른 이름·유형, 빈 값이나 공백을 발견하면 이미지 교체 전에 중단한다. 가입 설정은 변경하지 않는다.
4. **검증** · 배포 검사는 공개 설정인 `BATON_GOOGLE_ENABLED`만 추가로 대조한다. [실제 계정 검증](../../docs/social-login-api.md#구글-로그인-설정과-검증)까지 확인해야 한다. 컨테이너의 전체 환경, 인증 요청과 응답은 출력하지 않는다.
5. **중지** · 같은 잠금 아래 표시 파일을 제거하고 잠금을 푼 뒤 백엔드를 재배포한다. 꺼진 응답을 확인한 뒤 필요하면 별도 승인으로 파라미터 조회 권한도 회수한다. 표시 파일만 바꾸면 이미 실행 중인 서버의 설정은 유지된다.

### 카카오 로그인 운영

카카오 로그인은 기본으로 꺼져 있다. 구글 로그인과 신규 가입 설정은 그대로 유지한다. 운영 설치와 활성화에는 별도 승인이 필요하다.

1. **준비** · [카카오 앱과 복귀 주소](../../docs/social-login-api.md#카카오-로그인-설정과-검증)를 설정한다. 서울 SSM에 REST API 키를 `/baton/prod/BATON_KAKAO_CLIENT_ID`, 카카오 로그인용 클라이언트 시크릿을 `/baton/prod/BATON_KAKAO_CLIENT_SECRET`으로 각각 SecureString에 저장한다. [EC2 역할](../terraform/prod/iam.tf)의 `allow_kakao_login_parameters=true` 계획에서 두 경로의 개별 조회만 추가되는지 확인하고 승인 후 적용한다.
2. **설치** · 2장의 절차로 서버 도구를 설치한다. 알림 버전에서 출발할 때는 구글 로그인 도구를 먼저 설치한다. 구글 로그인을 켤 필요는 없다. 카카오 표시 파일 없이 백엔드를 배포하고 카카오 시작 API의 `404 AUTH_SOCIAL_UNAVAILABLE`과 기존 로그인 동작을 확인한다.
3. **활성화** · 운영자가 공통 배포 잠금을 잡고 `/opt/baton/enable-kakao-login` 일반 파일을 만든 뒤 잠금을 풀고 백엔드를 재배포한다. 표시 파일이 심볼릭 링크이거나, 두 설정의 조회·이름·유형·값 검사에 실패하면 이미지 교체 전에 중단한다. 프런트엔드 배포는 이 값을 조회하지 않는다.
4. **검증** · 공개 설정인 `BATON_KAKAO_ENABLED`와 시작 API의 `200`을 확인한다. 웹 연동 후 [실제 계정 검증](../../docs/social-login-api.md#카카오-로그인-설정과-검증)을 진행한다. 컨테이너의 전체 환경, 인가 주소, 코드와 쿠키를 출력하지 않는다.
5. **중지** · 같은 잠금 아래 카카오 표시 파일만 제거하고 잠금을 푼 뒤 백엔드를 재배포한다. 시작 API의 비활성 응답과 다른 로그인 방식 유지 여부를 확인한다. 필요하면 별도 승인으로 카카오 파라미터 조회 권한을 회수한다.

### 네이버 로그인 운영

기본값은 꺼짐이다. 설치와 활성화는 별도 승인 후 진행한다.

1. [네이버 앱과 복귀 주소](../../docs/social-login-api.md#네이버-로그인-설정과-검증)를 설정한다. 서울 SSM의 `/baton/prod/BATON_NAVER_CLIENT_ID`와 `/baton/prod/BATON_NAVER_CLIENT_SECRET`에 각각 SecureString으로 등록한다. [EC2 역할](../terraform/prod/iam.tf)에 `allow_naver_login_parameters=true`를 적용하기 전 두 경로의 개별 조회 권한만 추가되는지 확인한다.
2. 카카오 로그인 도구를 거쳐 네이버 버전을 설치한다. 다른 제공자를 활성화할 필요는 없다. 표시 파일 없이 백엔드 배포 후 네이버 시작 API에서 비활성 응답을 확인한다.
3. 공통 배포 잠금을 잡고 `/opt/baton/enable-naver-login` 일반 파일을 만든다. 중지할 때는 이 파일만 제거한다. 잠금을 풀고 백엔드를 재배포한다. 표시 파일이나 파라미터가 유효하지 않으면 이미지 교체 전에 중단한다.
4. `BATON_NAVER_ENABLED`와 시작 API의 응답(활성 200, 비활성 404), 기존 로그인과 신규 가입 설정을 확인한다. 전체 환경이나 인증 값은 출력하지 않는다. 웹 연동 후 실제 계정으로 검증한다.

### 알림 이메일 운영

**기본값은 꺼짐이다.** 서버 도구 설치와 앱 이미지 배포만으로 최초 발송을 시작하지 않는다. `enable-ses`는 가입 인증·비밀번호 재설정을 포함한 SES 연결용이다. 알림을 중지할 때 이 파일이나 가입 설정을 변경하지 않는다.

1. **준비** · 2장의 절차로 승인한 커밋의 서버 도구를 설치한다. `/opt/baton/current`와 운영 백엔드의 SHA, SES 사용 설정과 발신 도메인을 확인한다. 알림 설정을 지원하는 정상 버전으로 먼저 꺼진 상태를 확인한다. 백엔드 배포 시 [검사 함수](deploy.sh)가 가입·소셜 로그인·SES·알림 설정과 기준 시각만 골라 대조한다. 전체 환경이나 SMTP 자격 증명은 출력하지 않는다.
2. **시험 범위 확인** · 이 설정은 전체 발송 작업에 적용된다. 발송 대상이 승인된 시험 계정으로 한정되는지 확인한다. 다른 회원의 알림이 발생할 수 있다면 운영에서 시험용으로 켜지 않는다. 대상과 실제 발송 승인을 받은 뒤 격리된 환경에서 진행한다.
3. **설정 변경** · 운영자용 SSM에서 아래 Bash 예시의 마지막 인수 하나만 선택한다. 함수는 공통 배포 잠금을 잡고 파일을 바꾼 뒤 잠금을 푼다. 실패하면 다음 단계로 넘어가지 않는다.

```bash
set -euo pipefail
home=/opt/baton
source "$home/current/scripts/runtime.sh"
configure_notification_email start
```

| 인수 | 동작 |
| --- | --- |
| `start` | 최초 한 번만 실행한다. `state/notification-email-since`에 실행 시각을 UTC로 기록하고 `enable-notification-email`에 복사한다. 두 파일 모두 `/opt/baton` 기준이다. |
| `stop` | 알림 표시 파일만 제거한다. 최초 시각 파일은 보존한다. |
| `resume` | 저장된 최초 시각으로 표시 파일을 복구한다. 중지 중 쌓인 유효한 알림과 재시도도 처리될 수 있으므로 대기 대상을 먼저 확인한다. |

4. **적용** · 각 변경 후 백엔드 전용 SSM 배포 문서로 검증된 현재 SHA를 다시 배포한다. 설정이 달라지면 Compose가 컨테이너를 다시 만든다. 파일 변경이나 단순 재시작만으로는 반영되지 않는다. 발송 시작 기준은 `start`를 실행한 시각이다. 컨테이너 교체를 기다리는 동안 생긴 알림도 대상이 된다.
5. **확인** · 배포 결과와 앱 상태, 가입 설정과 SES 유지를 확인한다. 켜짐이면 `BATON_NOTIFICATION_EMAIL_ENABLED=true`와 저장한 UTC 시각(`YYYY-MM-DDTHH:MM:SS.ffffffZ`), 꺼짐이면 `false`와 빈 시각이어야 한다. 승인된 시험 계정에 정상 업무 흐름으로 알림 한 건만 생성한다. `notification_delivery`의 `SENT`는 SES 접수를 의미한다. 실제 받은 편지함에서 한 통만 도착했는지 별도로 확인하고 발송 ID, 배포 버전, 접수·수신 결과만 기록한다. 결과가 불분명하면 재발송하지 않는다.
6. **중지와 복구** · 예상하지 않은 발송이나 오류가 있으면 `stop` 후 백엔드를 다시 배포한다. 앱 교체가 실패하면 기존 설정이 남을 수 있다. 자동 복귀는 같은 배포에서 읽은 알림 설정을 사용한다. 이미지 복귀만으로 중지를 판단하지 않는다. 실행 중인 컨테이너에서 중지를 확인하고, 원인을 해결한 뒤 `resume`과 재배포로 재개한다. 이미 발송 중인 메일은 회수할 수 없다.

알림을 켠 채로 SES를 끄거나, 기준 파일이 없거나, 두 파일이 다르거나, 시각이 미래이거나 형식이 잘못되면 앱 교체를 중단한다. 기준이 유실되면 알림을 끈 상태에서 검증된 최초 값을 복구한다. 임의로 현재 시각이나 과거 시각을 입력하지 않는다.

## 4. 실패 대응

- SSM 명령 ID와 실행 결과를 확인한다. 검증 성공 시에만 `/opt/baton/state/backend` 또는 `frontend`에 현재와 직전 정상 SHA를 기록한다. 실패하면 마지막 정상 이미지를 다시 적용하고 재검증한다. 복귀하더라도 Actions는 실패한다. 첫 배포에 실패하면 해당 앱만 중지한다.
- SSM 시간 초과, 실행 취소, 서버 장애나 복귀 실패 때는 자동 복귀를 가정하지 않는다. 실제 컨테이너와 마지막 정상 SHA를 대조하고 기존 명령 종료를 확인한다. 필요하면 운영자가 같은 앱의 전용 문서에 검증된 이전 SHA를 지정해 복구한다.
- 배포 잠금 안에서 가입 설정을 한 번 읽어 자동 복귀에도 그대로 쓴다. **#45 이전 백엔드를 공개 환경의 복귀 대상으로 사용하지 않는다.** 구버전은 환경변수를 무시하고 검사 중에도 가입을 받을 수 있다. 배포와 복귀가 모두 실패하고 닫힘 설정에서 가입이 열린 응답까지 확인되면 백엔드만 중지한다. 이때 기존 회원도 API를 쓸 수 없다. 통신 장애만으로는 이 중지 조건이 성립하지 않는다. 즉시 차단을 지원하는 정상 SHA로 백엔드를 재배포하고 두 앱을 확인한다.
- 배포 중 짧은 중단이 생길 수 있다. DB 스키마와 데이터는 자동 복귀하지 않는다. 두 버전 모두 동작하는 Flyway 변경만 먼저 반영한다. ECR과 호스트 디스크 사용량을 점검하고 정상 버전을 보존한다.

## 5. AWS 없이 시험하기

[로컬 이미지](../docker/README.md)를 준비한 뒤 저장소 루트에서 Bash, Docker Compose, jq, curl, OpenSSL과 Python 3로 실행한다. 네트워크가 필요할 수 있다. 테스트는 별도 프로젝트, 임시 디렉터리와 무작위 포트를 쓰고 자기 자원만 정리한다.

```bash
bash infra/scripts/tests/check-notification.sh
bash infra/scripts/tests/check-google-login.sh
python3 -B infra/scripts/migrations/test_migrations.py
bash infra/scripts/tests/check-migration-rollout.sh
./gradlew bootJar
bash infra/scripts/tests/check-migrations.sh
bash infra/scripts/tests/check-rollout.sh baton-back:stage3 baton-front:stage3
```

[마이그레이션 통합 시험](tests/check-migrations.sh)은 격리 네트워크에서 빌드한 JAR, PostgreSQL, Redis를 기동한다. 이 시험에서 새로 만든 DB에만 이력 오류와 잘못된 인덱스를 주입한다. [모의 배포](tests/check-migration-rollout.sh)는 실패 시 복귀, 최초 배포 중지, 프런트엔드 독립성을 검사한다.

[설정 시험](tests/check-notification.sh)은 Compose 변경 허용 범위, 최초 시각 보존, 중지·재개와 잘못된 설정 거부를 확인한다. 컨테이너를 시작하지 않는다.

[소셜 로그인 설정 시험](tests/check-google-login.sh)은 모의 SSM 응답으로 구글·카카오·네이버 설정 여덟 조합을 대조한다. 비활성 또는 프런트 배포 시 미조회, 백엔드에만 제공자별 두 값 전달, 잘못된 자격 증명으로 교체 중단을 확인한다.

배포 통합 시험에는 세 제공자 로그인 설정을 지원하는 백엔드 이미지를 사용한다. 모두 끔 → 구글만 켬 → 구글과 카카오 켬 → 모두 켬 → 카카오와 네이버 켬 → 네이버만 켬 순으로 Nginx를 통해 시작 API의 비활성 `404`, 활성 `200`과 인가 서버 주소를 확인한다. 네이버를 끄는 도중 배포 실패를 유도하고 복귀 후 세 제공자의 비활성 응답을 확인한다. 외부 로그인 주소로 이동하지 않는다.

[통합 시험](tests/check-rollout.sh)은 잠금, 첫 실패, 독립 교체, 같은 이미지에서 가입 닫기·열기, 실패 복귀 후 다시 닫기, 데이터 컨테이너와 Redis 키 유지를 확인한다. [가입 화면](https://github.com/baton-26/baton-frontend/pull/85)의 버튼과 실제 API 응답을 함께 대조한다. 별도 DB에서만 회원을 생성한다. 알림 시험에서는 임시 자격 증명을 쓰고 SMTP 호스트를 컨테이너 내부로 고정한다. 기준 누락 시 교체 차단, 동일 이미지에서 활성화·재배포, 중지 요청 후 실패 복귀와 인증 메일 설정 유지를 검증한다. 세 번째 인수로 가입 설정 도입 전의 백엔드 이미지를 주면 구버전으로 복귀할 수 없을 때 백엔드만 중지하는 동작까지 확인한다. Terraform 모의 검사는 [인프라 안내](../terraform/README.md)를 따른다.

### 7-4-1 보안 점검과 7-4-2 장애 복구 시험

로컬 Docker에서 시험할 두 커밋으로 이미지를 먼저 빌드한다. [HTTPS 시험](https/README.md#로컬-리허설)에서 사용하는 OpenSSL 3과 로컬 Unix 소켓이 필요하다. 다음은 이미지 이름의 예다.

```bash
bash infra/scripts/tests/check-https.sh baton-back:check baton-front:check --recovery
bash infra/scripts/tests/check-rollout.sh baton-back:check baton-front:check
```

첫 명령에서 `--recovery`를 빼면 서비스 중단 시험을 생략한다. 두 명령은 별도 프로젝트를 만들고 각자 정리한다. 운영용 환경 파일과 실제 메일은 사용하지 않는다.

| 시험 | 통과 조건 |
| --- | --- |
| 웹과 데이터 접근 | Nginx만 로컬 포트를 사용한다. 내부 데이터 네트워크에는 백엔드·PostgreSQL·Redis만 연결된다. 비로그인 요청과 CSRF 값이 빠진 로그인을 거부한다. |
| 회원 정보 | 원장과 강사가 각자 자신의 ID·역할만 받는다. 로그인 쿠키의 보호 속성과 캐시 금지를 확인한다. 프록시와 두 앱 로그에 시험용 이메일·암호·쿠키 값·쿼리 표식이 남지 않는다. |
| 백엔드·DB | 격리된 컨테이너 안에서 JVM에 TERM, PostgreSQL에 QUIT를 차례로 보낸다. 각 서비스는 동일 컨테이너에서 한 번 자동 재시작하고, 두 계정의 기존 쿠키로 같은 ID와 역할을 조회할 수 있어야 한다. |
| Redis 응답 지연 | Redis를 일시 정지하면 로그인 상태 조회와 재발급은 503을 반환하고 쿠키는 그대로다. 정지 해제 후 기존 로그인과 재발급이 동작한다. |
| Redis 재시작 | 메모리의 로그인 기록이 사라진 뒤 이전 쿠키로 조회·재발급하면 401을 받는다. 새 로그인은 가능하다. |
| 배포 실패 | 두 번째 명령에서 잘못된 이미지를 배포하면 해당 앱만 직전 정상 이미지로 돌아온다. |

[복구 시험](tests/recovery.sh)은 실행 직전에 임시 프로젝트와 컨테이너의 소속을 대조한다. 재시작 횟수와 Docker 상태 검사를 최대 120초 기다린 뒤 HTTPS 요청을 확인한다. 출력 시간에는 상태 검사 주기가 포함된다. 실제 EC2 중단 시간이나 복구 보장 시간으로 해석하지 않는다.

### 7-4-3 k6 부하 시험

기존 HTTPS 검사에 쓰는 두 이미지와 로컬 k6를 준비한다. 시험 코드의 Python 검사는 외부 연결을 사용하지 않는다.

```bash
python3 -B -m unittest discover -s infra/scripts/tests/load
bash infra/scripts/tests/check-https.sh baton-back:check baton-front:check --load-local
bash infra/scripts/tests/check-https.sh baton-back:check baton-front:check --load-local-full
```

첫 번째 Docker 실행은 2명으로 16초간 조회한다. 두 번째는 아래 전체 시나리오다. 두 시험 모두 자동으로 별도 프로젝트를 만들고 종료한다. 개인 k6 설정과 프록시를 비우고, 전용 호스트 `load.baton.invalid`를 루프백으로 지정한다. 로컬 k6에서만 임시 인증서 검증을 끄며, [EC2 시험](../terraform/load-test/README.md)은 사설 IP를 고정하고 임시 CA를 검증한다. 리디렉션을 따라가지 않는다.

1. 원장과 강사의 임시 가입·인증을 확인한다. 새 DB에서 두 가상 계정을 바탕으로 서로 다른 ID를 가진 회원을 준비한다. 운영 데이터와 메일 발송은 사용하지 않는다.
2. k6는 CSRF 토큰을 받은 뒤 회원별로 로그인하고 각자의 세션을 유지한다. 한 IP의 인증 제한을 지키도록 로그인 사이에 2.05초 쉰다. 로그인 POST 지연은 따로 기록한다.
3. 10명, 50명, 100명까지 각각 10초간 늘리고 60초간 유지한다. 8-4에서는 홈·내 정보·지역·추천 목록·매칭 상세·면접 목록과 상세에 원장 공고 또는 강사 프로필을 더해 1명당 8개 경로를 순환한다. 요청 사이에 0.8~1.2초 쉰다. 브라우저와 별도 시험이다. 가상 회원 두 명마다 공고 두 개, 대기 추천과 조율 중 면접 하나씩을 만든다. 자동 보충 주기를 두 시간으로 늦춰 시험 중 데이터가 달라지지 않게 한다.
4. [시나리오](tests/load/scenario.js)는 HTTP 상태 외에도 회원 ID·역할과 지역 응답을 확인한다. 유지 구간별 조회 수를 60으로 나눠 초당 요청 수를 구한다. 응답 시간은 전송부터 수신 완료까지의 k6 요청 시간이다. p95는 요청의 95%가 그 시간 안에 끝났다는 뜻이다.
5. 초기 통과 기준은 구간별 오류율 1% 미만, 전체 및 경로별 p95 1초 미만, 최소 인원수의 8배 조회다. 다른 쌍의 매칭과 면접은 404여야 한다. 누적 오류율 5% 이상 또는 구간 p95가 3초에 도달하면 초기 유예 후 중단한다. EC2는 같은 구간에서 [두 서버의 CPU와 가용 메모리](tests/load/sample.py)를 2초마다 확인한다. 소규모 읽기 전용 자료를 쓴 결과로 실제 가입 폭주나 장기 용량을 판단하지 않는다.

### Blue-Green 배포 비교

[6단계 시험 환경](../terraform/load-test/README.md)에서 사용할 이미지 조합을 먼저 로컬에서 검사한다. Git 이력에 [기존 배포 도구](https://github.com/baton-26/baton-backend/commit/30e3bd97caa4eba3f771c432ec74ddf96055e39a)가 필요하다. Docker Compose v2, jq, Python 3.10 이상, k6 2.3.0과 새 백엔드의 정기 작업 인계 지원, 프론트의 배포 식별자 지원을 확인한다. 모든 이미지에 `org.opencontainers.image.revision` 라벨을 40자리 SHA로 넣는다. 프론트는 `--build-arg BATON_DEPLOYMENT_ID=<같은 SHA>`로 빌드한다.

아래 예시는 기존 백엔드와 새 백엔드의 마이그레이션 목록이 같고, 프론트는 두 방식에서 같은 이미지일 때 사용한다. 각 실행은 로컬 Docker의 새 프로젝트에서만 동작한다. 아래 이름을 로컬 태그로 바꾸고 Bash로 실행한다.

```bash
set -euo pipefail
logs=$(mktemp -d)
for method in legacy bluegreen; do
  bash infra/scripts/tests/check-https.sh baton-back:before baton-front:before \
    --compare-local "$method" backend baton-back:after deploy 2 > "$logs/$method.log"
  grep '^{"seconds":' "$logs/$method.log" > "$logs/$method.json"
done
python3 -B infra/scripts/tests/load/results.py compare "$logs/legacy.json" "$logs/bluegreen.json"
```

- 프론트 비교는 마지막 네 인자를 `frontend baton-front:after deploy 2`로 바꾼다. 복귀 시험은 `deploy`를 `rollback`으로 바꾼다. 후보 경로로 바꾼 직후의 배포 검사만 강제로 실패시킨다. 대상 앱의 최종 SHA, Nginx와 DB·Redis 컨테이너 유지, 기존 두 계정의 세션을 대조한다. 의도한 실패가 발생하지 않거나 다른 이유로 중단되면 결과를 채택하지 않는다.
- 양쪽 모두 이미지를 미리 준비한다. Blue-Green은 처음 프록시를 연결하고 같은 버전을 슬롯으로 옮긴 다음 측정한다. 최초 설정, 이미지 전송, 로그인 시간은 제외한다. 배포 시간은 도구 실행에서 성공 또는 복귀 확인까지, 복귀 시간은 최초 검사 실패부터 도구가 복귀를 마칠 때까지다.
- [회원 조회](tests/load/members.js)는 일반 시험의 8개 경로를 한 요청당 1초씩 쉬며 순환한다. [고정 관측](tests/load/compare.js)은 별도로 250ms마다 홈페이지와 로그인한 내 정보 API를 함께 호출한다. 로그인은 가상 회원별로 한 번만 한다. 로컬은 정상 전환 60초, 복귀 100초다. 회차마다 양쪽의 초기 이미지와 후보 이미지 ID가 일치해야 한다.
- [판정](tests/load/results.py)은 회원 조회와 경로별 관측을 분리한다. 502는 전체 5xx의 부분집합이다. 실패한 요청을 시작한 시각부터 다음 성공 요청을 시작한 시각까지를 합산한다. p95는 성공한 응답만 사용하고, 기준값이 0이면 감소율을 계산하지 않는다. 관측 누락·500ms 초과 간격·배포 전후 2초 미만의 관측·복귀 미확인은 무효다. 유효한 회차의 `clean`은 관측한 실패가 없을 때만 참이다. 기존 방식의 오류를 비교할 수 있게 요청 오류만으로 k6를 조기 종료하지 않는다.
- 관측 간격보다 짧은 중단은 놓칠 수 있다. 같은 호스트의 로컬 수치로 AWS 성능을 예측하지 않는다. 중복 저장과 열어 둔 화면은 [별도 브라우저 검사](bluegreen/README.md)로 확인한다. 원시 응답, 로그인 쿠키, 메일 인증 정보는 결과에 넣지 않는다.

### 7-4-4 재구축 예행연습

Docker, Compose v2, Python 3.10 이상, AWS CLI v2, jq와 OpenSSL을 사용한다. 저장소 루트에서 양쪽 release 커밋으로 빌드한 로컬 이미지 이름을 넘긴다. 실제 AWS 계정 설정은 MinIO에 전달되지 않는다.

```bash
python3 -B -m unittest discover -s infra/scripts/tests/rebuild
docker pull "$(cd infra/scripts/backup && python3 -B -c 'from postgres import IMAGE;print(IMAGE)')"
docker pull "$(cd infra/scripts/backup && python3 -B -c 'from drill import MINIO;print(MINIO)')"
python3 -B infra/scripts/tests/rebuild/local.py "${BACKEND_IMAGE:?}" "${FRONTEND_IMAGE:?}"
```

가상 회원 두 명을 가진 임시 DB를 생성하고 백업 후에만 추가한 지역 행으로 WAL 재생을 확인한다. 원본 DB가 사라진 뒤 새 DB로 구조와 공개 데이터만 옮긴다. 회원 테이블이 비어 있는지 확인한 다음 일회용 인증서와 새 계정으로 로그인·세션 분리와 지역 API를 검증한다. 실제 S3와 ECR은 [승인된 AWS 재구축 훈련](../terraform/rebuild/README.md)에서만 사용한다.
