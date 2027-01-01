# 임시 EC2 부하 시험과 Blue-Green 배포 비교

새로운 일회용 작업 폴더에서 진행한다. 이 디렉터리는 로컬 상태를 쓰며 운영 백엔드, DNS, 인증서, 백업, DB를 사용하지 않는다. 서울의 별도 VPC에서 같은 가용 영역에 두 서버를 만든다.

| 역할 | 사양 | 접근 |
| --- | --- | --- |
| 대상 | t3.medium, 암호화 gp3 20GB + 30GB | 실행기 사설 IP에서 TCP 18443만 수신. SSM과 이번 시험의 비공개 ECR 한 곳만 읽기 |
| 실행기 | t3.small, 암호화 gp3 10GB | 수신 없음. SSM 관리 채널과 k6 2.3.0 |

일반 공인 IPv4는 설치와 SSM 연결에 쓰고 SSH는 열지 않는다. 각 서버는 부팅 시 55분 후 전원 종료를 예약한다. OS가 종료되면 인스턴스와 세 디스크를 삭제하도록 설정했다. 부팅 실패나 네트워크·IAM 정리까지 보장하지 않으므로 반드시 직접 정리 결과를 확인한다.

## 사전 검증

[로컬 시험](../../scripts/README.md#7-4-3-k6-부하-시험)을 먼저 실행한다. Terraform, AWS CLI v2, Python 3.10 이상이 필요하다. 아래 명령은 백엔드 저장소 루트에서 실행한다. MFA로 전환한 `BatonOperator` 세션과 검토한 계정 번호, Ubuntu AMI, 이미지별 전체 커밋 SHA를 준비한다. 배포 비교에는 [기준 이력](https://github.com/baton-26/baton-backend/commit/30e3bd97caa4eba3f771c432ec74ddf96055e39a)이 남은 작업 폴더를 사용한다.

```bash
umask 077
tf=infra/terraform/load-test
terraform -chdir="$tf" init
terraform -chdir="$tf" fmt -check -recursive
terraform -chdir="$tf" validate
terraform -chdir="$tf" test
terraform -chdir="$tf" state list
```

첫 실행은 상태 파일이 없다는 응답이 정상이다. 기존 상태가 있으면 소유자와 작업을 먼저 확인한다. `TF_VAR_aws_account_id`와 `TF_VAR_ubuntu_ami_id`를 지정하고 승인받은 계정과 일치하는지 확인한다. 새 실행 식별자와 실제 생성 계획을 대조한다.

```bash
export TF_VAR_run_id=$(openssl rand -hex 4)
export TF_VAR_runtime_boundary_arn="arn:aws:iam::${TF_VAR_aws_account_id:?}:policy/BatonLoadRuntimeBoundary"
terraform -chdir="$tf" plan -out=load.tfplan
terraform -chdir="$tf" show load.tfplan
```

예상 계획은 VPC·서브넷·인터넷 게이트웨이·라우팅 표·연결 각 1개, 보안 그룹 2개, 역할·인라인 정책·인스턴스 프로필 각 2개, EC2 2개, 이번 실행의 비공개 ECR 1개로 총 16개 추가다. IPv4와 디스크는 EC2에 포함한다. 기존 변경·삭제나 별도 유료 항목이 있으면 적용하지 않는다.

두 역할에 같은 계정의 `BatonLoadRuntimeBoundary`가 적용돼야 한다. 실행기는 SSM 채널만 사용한다. 대상은 ECR 인증과 `LoadRun`이 일치하는 해당 저장소의 이미지 읽기만 추가한다. 운영 ECR, 운영 비밀값, S3 백업을 읽는 권한이 없는지 확인한다. 실행별 역할과 저장소는 시험 종료 때 제거한다. 운영자 역할과 공통 경계 정책은 유지한다.

Terraform 실행자에게는 시험 서버 생성과 정리에 더해 이번 `LoadRun` 태그가 붙은 인스턴스의 `ec2:ModifyInstanceAttribute` 권한이 필요하다. 공급자는 생성 요청 후 종료 동작을 다시 설정할 수 있다. 이때 권한 오류가 나도 두 서버가 과금 중일 수 있다. 재적용하기 전에 EC2에서 실제 종료 동작, 디스크 연결, 자동 삭제 여부를 확인한다. 설정이 맞는 경우에만 해당 시험 상태를 새로 읽고 교체 표시를 해제한 뒤 변경이 없는지 확인한다.

## 회원 화면 관찰

Ubuntu 24.04 최소 이미지에서는 Playwright 자체가 `libatomic.so.1`을 사용한다. `libatomic1`을 먼저 설치하고 실행기 버전을 확인한 뒤 Chromium 설치를 시작한다. 브라우저 설치에 실패해도 별도 k6 결과는 남을 수 있다. 출력에서 두 역할과 두 웹 조합이 모두 있고 `incomplete`가 없는지 확인한다.

8-3과 8-4를 연속 실행할 때만 아래 `exercise.py` 명령에 `--browser`를 추가한다. 실행기 한 대에서만 임시 Python 환경과 Chromium을 설치하고 부하 시험 전에 [브라우저 검사](../../scripts/tests/load/browser.py)를 수행한다. 설치와 실행 시간도 55분 안에 포함한다. 이 옵션을 생략하면 외부 웹을 요청하지 않는다.

- 시작 전 Vercel의 운영 배포와 두 ECR 이미지가 고정한 release와 같은지 확인한다. 웹을 전환한 뒤에는 실행하지 않는다. 공개 사이트에 k6를 연결하지 않는다. [Vercel 기준](https://vercel.com/docs/production-checklist#load-testing)에 따라 동시 접속, 반복 부하나 자동 재시도를 하지 않는다.
- 원장과 강사 각각 한 명의 화면을 순차로 연다. 루프백 프록시가 HTML·정적 파일을 해당 프론트에서 읽고, 로그인·업무 API는 항상 격리 서버에만 보낸다. 웹에는 쿠키 존재 여부만 알려 준다. 실제 회원과 운영 DB를 사용하지 않는다. 알림함, 실제 가입, 메일 발송, 응답 제출과 일정 확정은 측정하지 않는다.
- 새 브라우저 컨텍스트에서 로그인 페이지가 보이는 시간, 로그인 클릭부터 실제 추천 표시까지, 업무 화면 이동부터 가상 회원 자료 표시까지, 추천함 재방문을 구분한다. 요청 실패나 빈 화면은 미측정으로 남긴다. 두 프론트의 동일 역할·동일 단계만 짝지어 본다. 이 조건은 서울 실행기의 중계 비용을 포함하고 일반 사용자의 인터넷·실제 Vercel API 경로를 재현하지 않는다. 단일 관찰값에 통계적 향상률을 부여하지 않는다.

## 실행과 정리

비용과 권한을 승인받은 경우에만 검토한 계획을 적용한다. 이미지 보관량과 전송량도 예상 비용에 포함한다.

```bash
terraform -chdir="$tf" apply load.tfplan
terraform -chdir="$tf" output instances
```

### 시험 이미지 준비

양쪽 이미지는 빌드한 뒤 운영과 분리된 `baton-load-<실행 번호>` 하나에 올린다. Linux amd64 이미지에 `org.opencontainers.image.revision`을 전체 SHA로 넣는다. 프론트는 같은 SHA로 `BATON_DEPLOYMENT_ID`도 지정한다. 검토된 이전·후보 이미지와 서로 같은 Flyway 목록을 사용한다. 같은 태그에 다시 게시할 수 없다.

아래 코드는 **승인 후** 실행하는 Bash 예시다. 저장소 주소, 계정, 실행 번호를 먼저 대조한다. 현재 폴더와 `FRONT_PATH`는 각각 두 저장소의 루트다. `SERVICE`는 교체할 앱 이름이다. 백엔드와 프론트의 초기 버전에 더해 그 앱의 후보만 게시한다. 두 초기 버전만 필요한 일반 부하 시험에서는 후보 호출을 생략한다.

```bash
(
set -euo pipefail
umask 077
account=$(aws sts get-caller-identity --query Account --output text)
repo=$(terraform -chdir="$tf" output -raw test_repository)
[[ $account == "$TF_VAR_aws_account_id" && $TF_VAR_run_id =~ ^[a-f0-9]{8}$ ]]
[[ $repo == "$account.dkr.ecr.ap-northeast-2.amazonaws.com/baton-load-$TF_VAR_run_id" ]]
# 레지스트리 인증은 시험 전용 Docker 설정에서만 사용한다.
auth=$(mktemp -d)
trap 'rm -f "$auth/config.json"; rmdir "$auth" 2>/dev/null || true' EXIT
aws ecr get-authorization-token --region ap-northeast-2 --query 'authorizationData[0].authorizationToken' --output text |
  jq -R --arg registry "${repo%/*}" '{auths:{($registry):{auth:.}}}' > "$auth/config.json"

# 현재 작업 폴더의 미커밋 변경을 섞지 않고 지정한 커밋에서 이미지를 만든다.
publish_test_image() {
  local kind=$1 sha=$2 path=.
  [[ $sha =~ ^[0-9a-f]{40}$ && $kind =~ ^(frontend|backend)$ ]]
  if [[ $kind == frontend ]]; then
    path=${FRONT_PATH:?}
    set -- --build-arg "BATON_DEPLOYMENT_ID=$sha"
  else
    set --
  fi
  git -C "$path" archive "$sha" |
    docker build --platform linux/amd64 --label "org.opencontainers.image.revision=$sha" \
      "$@" --tag "$repo:$kind-$sha" -
  docker --config "$auth" push "$repo:$kind-$sha"
}
publish_test_image backend "$BACKEND_SHA"
publish_test_image frontend "$FRONTEND_SHA"
publish_test_image "$SERVICE" "$CANDIDATE_SHA"
)
```

### 실행 방식 선택

두 인스턴스가 SSM 온라인인지 확인한다. 한 환경에서 아래 두 명령 중 하나만 실행한다. [실행 도구](../../scripts/tests/load/exercise.py)가 ECR의 계정·저장소·태그를 대조하고 다이제스트로 고정한다. 대상 서버는 최초 한 번만 디스크와 캐시를 준비한다. 아카이브는 역할별 파일로 제한하고 SSM으로 나눠 전송해 전체 체크섬을 검증한다.

```bash
# Blue-Green 6단계. SERVICE는 backend 또는 frontend, outcome은 deploy 또는 rollback이다.
python3 -B infra/scripts/tests/load/exercise.py --run "$TF_VAR_run_id" \
    --backend "$BACKEND_SHA" --frontend "$FRONTEND_SHA" \
    --compare "$SERVICE" --candidate "$CANDIDATE_SHA" --outcome deploy --members 10

# 7-4-3 일반 부하 시험만 진행할 때
python3 -B infra/scripts/tests/load/exercise.py --run "$TF_VAR_run_id" \
    --backend "$BACKEND_SHA" --frontend "$FRONTEND_SHA"
```

비교는 같은 두 서버에서 기존 방식과 Blue-Green을 한 차례씩 실행한다. 회차마다 새 Compose 프로젝트, 시험 DB와 세션을 만든다. 로그인 이후 10명, 50명 또는 100명으로 고정해 정상 배포는 120초, 강제 복귀는 180초 관측한다. 실행기와 대상의 시계 동기화, 두 호스트의 CPU·가용 메모리와 대상의 DB 연결 표본도 검사한다. 기본값은 한 쌍이다. `--reverse`로 첫 순서를 바꿀 수 있다. `--pairs 2`는 같은 두 서버에서 순서를 뒤집어 두 번째 쌍까지 관측한다. 55분 종료 예약과 임시 인증의 남은 시간, CPU 크레딧과 예산을 먼저 확인한다. 시간이 부족하면 한 쌍으로 제한한다. 공개 웹을 읽는 `--browser`와 함께 실행할 수 없다. [판정 기준과 한계](../../scripts/README.md#blue-green-배포-비교)를 함께 본다.

실행기는 이번 상태와 AWS의 인스턴스 태그, 사설 주소, 스냅샷 출처가 없는 새 30GB EBS의 연결을 대조한다. SSM으로 허용 목록의 코드만 전달한다. 대상에서 실제 디스크 일련번호와 미사용 여부를 확인한 뒤 처음 한 번만 ext4를 만든다. 다시 포맷하지 않는다. 앱 비밀값은 대상에서 새로 생성한다. 시험용 CA 공개 인증서만 실행기로 넘긴다.

Linux에서 PostgreSQL 18이 시작 직후 권한 오류로 종료되면 시험용 마운트 지점과 실제 데이터 폴더를 구분한다. 새 빈 마운트 지점만 운영과 같이 0755로 준비한다. 바깥 시험 폴더와 내부 데이터 폴더는 0700을 유지한다. 기존 경로 전체의 권한을 재귀적으로 바꾸지 않는다.

### 정리

준비 실패, 조기 종료, 측정 완료 모두 다음 절차를 수행한다. 실행 식별자, 인스턴스·디스크 ID를 먼저 보관한다. 정리 계획의 모든 삭제 대상이 이번 실행에 속하는지 확인한 뒤 적용한다.

```bash
terraform -chdir="$tf" plan -destroy -out=cleanup.tfplan
terraform -chdir="$tf" show cleanup.tfplan
terraform -chdir="$tf" apply cleanup.tfplan
terraform -chdir="$tf" state list
```

상태가 비어 있고 AWS에서 해당 인스턴스가 종료됐는지 확인한다. `LoadRun=baton-load-<실행 식별자>` 기준으로 EBS·보안 그룹·VPC·서브넷·라우팅 표·게이트웨이와 두 IAM 역할·프로필, 해당 실행의 ECR과 이미지가 남지 않았는지 확인한다. 이 저장소에만 `force_delete`를 적용하므로 정리 전에 반드시 실행 번호와 보관할 결과를 대조한다. 삭제 전파가 늦으면 다시 확인한다. 시험 도중 추가한 한시 권한이 있으면 회수하고 이번 상태·계획 파일은 유출되지 않도록 정리한다.
