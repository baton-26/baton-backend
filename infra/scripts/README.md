# 바톤 앱 배포와 복귀

[백엔드 CD](../../.github/workflows/cd.yml)와 [프론트엔드 CD](https://github.com/baton-26/baton-frontend/blob/develop/.github/workflows/cd.yml)는 각 원본 저장소의 보호된 `release`에 반영된 커밋을 배포한다. 일반 개발 PR과 포크는 배포하지 않는다. 기본 점검 주소는 EC2의 `127.0.0.1:18080`이다. [EC2 내부 HTTPS와 인증서 적용](https/README.md)은 선택 단계다. 외부 포트와 웹 전환은 별도 관리한다.

## 1. 적용 전 확인

- [기반 구성](../terraform/README.md)과 [배포 권한 정의](../terraform/prod/deployment.tf)를 검토한다. 별도의 운영자가 [GitHub OIDC](https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-aws) 공급자 유무와 두 저장소의 `sub` 형식을 확인한다. 조직과 저장소의 불변 ID가 들어간 `release` 주체만 허용한다. 사용자 지정 주체나 GitHub Environment를 쓰면 먼저 정확한 주체를 재검토한다.
- 같은 공급자가 있으면 새로 만들거나 임의로 변경하지 않는다. 관리 주체와 가져오기 여부를 정한 후 진행한다. 초기 계획은 공급자 1개, 역할 2개, 인라인 정책 2개, 전용 SSM 문서 2개를 예상한다. Terraform 계획에서 EC2 교체, 삭제 또는 예상 밖의 변경이 보이면 중단한다. 운영자가 승인된 계획을 적용한다.
- 각 GitHub 원본의 Actions **Variables**에 그 앱의 `deploy_role_arns` 출력값을 `BATON_DEPLOY_ROLE_ARN`으로, 같은 `instance_id`를 `BATON_INSTANCE_ID`로 등록한다. AWS 액세스 키나 DB 비밀번호를 넣지 않는다. SSM Agent는 [ENV_VAR 전달](https://docs.aws.amazon.com/systems-manager/latest/userguide/documents-syntax-data-elements-parameters.html)을 지원해야 한다.
- GitHub의 역할에는 해당 앱의 ECR 게시, 전용 문서와 지정 EC2로의 명령 전송, 서울 리전 명령 결과 조회만 허용한다. [GetCommandInvocation](https://docs.aws.amazon.com/service-authorization/latest/reference/list_ssm.html)은 명령별 ARN으로 좁힐 수 없다. 다른 운영 명령도 출력에 비밀값을 남기지 않는다.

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

1. 서버의 `/data` 마운트와 빈 `/data/postgres`, 컨테이너가 없는 상태를 확인한다. EC2에 jq, curl, flock과 [AWS CLI v2](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html)가 필요하다. Ubuntu에서 AWS CLI가 없으면 운영자가 SSM으로 `sudo snap install aws-cli --classic`을 실행하고 `/snap/bin/aws --version`을 확인한다. EC2 역할의 임시 자격 증명을 사용한다.
2. 검토한 백엔드 커밋의 저장소 루트에서 실행한다. `BATON_ACCOUNT_ID`, `BATON_INSTANCE_ID`, `BATON_VOLUME_ID`는 운영자가 확인한 계정 번호, EC2 ID와 **데이터** 볼륨 ID다. [패키지 생성](package-server.sh)은 Git에 기록된 파일 12개만 읽는다. 로컬 설정·상태·인증 정보는 전달하지 않는다. SSM 명령 ID를 보관하고 최종 결과가 Success인지 확인한다.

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
4. 이후 같은 절차는 Compose와 Nginx 설정이 일치할 때 배포 도구만 바꾼다. 서버 설정은 앱 이미지와 별도 관리한다. 기존 바인드 마운트가 참조하는 버전 디렉터리를 제거하지 않는다.
5. 배포 검사가 대조하는 응답을 바꾸는 앱 변경은 `release`에 반영하기 전에 이 절차로 배포 도구를 먼저 바꾼다. 서버의 배포 도구가 이전 검사를 쓰면 새 이미지가 검사에 실패해 직전 버전으로 복귀하고 CD가 실패한다.

## 3. 앱별 배포

1. 원본 `develop`에서 `release`로 PR을 만들고 필수 CI 성공 후 **Create a merge commit**으로 병합한다. 첫 배포는 백엔드 성공을 확인한 뒤 프론트엔드를 진행한다. 프론트엔드 병합 전 Vercel이 어느 브랜치를 운영에 반영하는지도 확인한다.
2. Actions가 `linux/amd64` 이미지를 SHA 태그로 게시한다. 이미 있는 태그는 재사용하고, 현재 release와 다른 SHA의 명령은 보내지 않는다. [앱 교체](deploy.sh)는 공통 잠금을 최대 360초 기다린다. 같은 네트워크에서 Nginx는 Docker DNS로 교체한 주소를 다시 찾는다.
3. 대상 앱의 이미지 ID와 태그, Docker 상태, Nginx 경유 응답을 검사한다. 프론트엔드는 홈과 정적 파일의 200, 백엔드는 컨테이너 내부 Actuator와 프록시의 Actuator 차단을 확인한다. 로그인 없이 읽는 업무 API가 없어 현재는 로그인하지 않은 요청의 401로 프록시 전달을 확인한다. 공통 오류 형식의 오류 코드(`AUTH_LOGIN_REQUIRED`)와 요청 경로(`instance`)를 대조한다. 복귀할 때도 같은 검사를 쓰므로 공통 오류 형식 이전 이미지의 Spring 기본 404도 받아들이며, 그 이미지로 복귀할 일이 없어지면 이 분기를 지운다. 업무 API 구현 후 실제 성공 응답 검사로 바꾼다.
4. 첫 정상 배포 후 양쪽 주소를 모두 점검한다. 현재 프론트엔드는 미리보기 세션을 사용하며 실제 회원 로그인은 아직 검증 대상이 아니다. IAM, SecureString, ECR, SSM과 실제 EC2에서의 배포 검증은 로컬 시험과 구분한다.

## 4. 실패 대응

- SSM 명령 ID와 실행 결과를 확인한다. 검증 성공 시에만 `/opt/baton/state/backend` 또는 `frontend`에 현재와 직전 정상 SHA를 기록한다. 실패하면 마지막 정상 이미지를 다시 적용하고 재검증한다. 복귀하더라도 Actions는 실패한다. 첫 배포에 실패하면 해당 앱만 중지한다.
- SSM 시간 초과, 실행 취소, 서버 장애나 복귀 실패 때는 자동 복귀를 가정하지 않는다. 실제 컨테이너와 마지막 정상 SHA를 대조하고 기존 명령 종료를 확인한다. 필요하면 운영자가 같은 앱의 전용 문서에 검증된 이전 SHA를 지정해 복구한다.
- 배포 중 짧은 중단이 생길 수 있다. DB 스키마와 데이터는 자동 복귀하지 않는다. 두 버전 모두 동작하는 Flyway 변경만 먼저 반영한다. ECR과 호스트 디스크 사용량을 점검하고 정상 버전을 보존한다.

## 5. AWS 없이 시험하기

[로컬 이미지](../docker/README.md)를 준비한 뒤 저장소 루트에서 Bash, Docker Compose, jq, curl, OpenSSL과 Python 3로 실행한다. 네트워크가 필요할 수 있다. 테스트는 별도 프로젝트, 임시 디렉터리와 무작위 포트를 쓰고 자기 자원만 정리한다.

```bash
bash infra/scripts/tests/check-rollout.sh baton-back:stage3 baton-front:stage3
```

[통합 시험](tests/check-rollout.sh)은 잠금, 첫 실패, 두 앱의 독립 교체, 동일 버전 재실행, 잘못된 이미지 자동 복귀, 데이터 컨테이너와 Redis 키 유지를 확인한다. Terraform 모의 검사는 [인프라 안내](../terraform/README.md)를 따른다.
