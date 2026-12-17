# 서울 리전 EC2 배포 준비

[Docker 통합 환경](../docker/README.md)을 Ubuntu 24.04 LTS 한 대에 올리기 위한 구성이다. 이 단계에서 서버는 외부 요청을 받지 않는다. 앱 배포, GitHub 배포 권한, DNS, 인증서와 백업은 별도 작업이다.

| 디렉토리 | 관리 대상 |
| --- | --- |
| [bootstrap](bootstrap/state.tf) | 비공개 S3 상태 버킷, 암호화, 버전 관리, HTTPS 강제 및 [월 사용료 알림](bootstrap/budget.tf) |
| [prod](prod/compute.tf) | 서울 VPC, 고정 IP, EC2, 루트와 데이터 EBS, SSM 및 ECR 접근 권한, 앱별 비공개 저장소 두 개 |

## AWS 계정 없이 검증하기

저장소 루트에서 실행한다. Terraform 1.10 이상 2.0 미만과 Bash가 필요하다. 처음에는 공급자 다운로드를 위해 HashiCorp 레지스트리에 접속한다. 공급자 잠금 파일 두 개는 저장소에서 관리한다.

```sh
(
  set -eu
  cd infra/terraform
  terraform fmt -check -recursive -diff
  for dir in bootstrap prod; do
    terraform -chdir="$dir" init -backend=false -lockfile=readonly -input=false
    terraform -chdir="$dir" validate
    terraform -chdir="$dir" test
  done
)
```

[상태 저장소 테스트](bootstrap/tests/state.tftest.hcl)와 [서버 테스트](prod/tests/server.tftest.hcl)는 [모의 AWS 공급자](https://developer.hashicorp.com/terraform/language/tests/mocking)로 계획만 계산한다. 실제 계정의 권한, 가용 영역의 용량, AMI 존재 여부, 예산 메일 발송과 부팅 성공은 별도 확인이 필요하다.

### 데이터 디스크 보호 시험

[디스크 테스트](prod/tests/check-volume.sh)는 네트워크를 차단한 컨테이너의 메모리 파일에만 ext4를 만든다. 실제 디스크, 마운트 권한, AWS 자격 증명은 전달하지 않는다. 먼저 [백엔드 이미지](../../Dockerfile)를 `baton-back:stage3` 태그로 준비한다.

```sh
docker run --rm --pull=never --network none --cap-drop ALL \
  --security-opt no-new-privileges --read-only \
  --tmpfs /tmp:rw,noexec,nosuid,size=64m \
  --mount "type=bind,source=$PWD/infra/terraform/prod/mount-data.sh,target=/check/mount-data.sh,readonly" \
  --mount "type=bind,source=$PWD/infra/terraform/prod/tests/check-volume.sh,target=/check/check-volume.sh,readonly" \
  --entrypoint /bin/bash baton-back:stage3 /check/check-volume.sh
```

## 실제 구축 전 확인할 사항

1. 계정 관리자가 루트 MFA와 별도의 운영자 임시 인증을 준비한다. `aws sts get-caller-identity` 결과와 사전에 확인한 바톤 계정 번호를 대조한다. 다른 프로젝트의 기본 프로필이나 장기 액세스 키를 사용하지 않는다.
2. [무료 플랜의 EC2 대상 목록](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-free-tier-usage.html)에는 `t3.medium`이 없다. 요금제와 비용을 확인하고 실제 생성 승인을 받은 뒤에만 적용한다. 계정 전체 월 예산은 50 USD이고 세금과 크레딧을 제외한 실제 비용이 80%, 100%를 넘으면 알린다. 알림은 지출을 자동으로 차단하지 않는다.
3. 두 구성에 같은 `aws_account_id`를 명시한다. `bootstrap`에는 운영용 `budget_email`도 필요하다. 알림 주소가 상태에 저장되므로 상태 접근을 운영자에게만 허용한다. 로컬 설정은 각각의 `terraform.tfvars`에서 관리한다.
4. `prod`의 `ubuntu_ami_id`는 [Canonical의 공식 이미지 조회 방법](https://documentation.ubuntu.com/aws/aws-how-to/instances/find-ubuntu-images/)에 따라 서울 리전의 `/aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id`를 확인해 고정한다. 계정 소유자, 이미지 이름과 아키텍처도 구성에서 검사한다.

### 상태 저장소와 적용 순서

- **최초 한 번** · 기존 상태와 버킷 유무를 먼저 확인한다. 새 환경은 `infra/terraform`에서 `terraform -chdir=bootstrap init`으로 로컬 상태를 준비한다. 승인된 계획으로 버킷과 알림을 만든 뒤 상태를 S3로 옮긴다. 기존 환경에서는 로컬 상태로 다시 시작하지 않는다.
- **상태 이전** · `infra/terraform/production.tfbackend`에 아래 두 값을 채운다. `bucket`은 `bootstrap`의 `state_bucket` 출력값이다. [백엔드 예시](bootstrap/backend.tf.example)를 `bootstrap/backend.tf`로 복사하고 `infra/terraform`에서 `terraform -chdir=bootstrap init -migrate-state -backend-config=../production.tfbackend`를 실행한다. 이전한 상태와 버킷 버전을 확인한다.
- **후속 작업** · 새 체크아웃에서 기존 버킷을 쓸 때도 `bootstrap/backend.tf`를 먼저 복사한다. 각 디렉토리에서 `init -backend-config=../production.tfbackend`로 초기화한다. 두 [S3 백엔드](https://developer.hashicorp.com/terraform/language/backend/s3)는 각각 `bootstrap/terraform.tfstate`와 `prod/terraform.tfstate`에 저장하고 잠금 파일을 사용한다.
- **계획 검토** · 각 단계에서 `terraform plan -out=review.tfplan`으로 대상 계정과 생성·교체·삭제 내역을 검토한다. 서버 초기화 코드나 AMI 변경은 EC2를 교체할 수 있다. 상태와 실행 계획에는 민감한 값이 포함될 수 있으므로 공유하지 않는다.

```hcl
bucket              = "<state_bucket 출력값>"
allowed_account_ids = ["<바톤 계정 번호>"]
```

### 서버 기동과 DB 보호

- [네트워크](prod/network.tf)는 전용 VPC와 서브넷을 사용한다. 고정 IP를 먼저 연결하고 SSH와 웹 수신을 닫는다. [SSM](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager.html)으로 접속한다.
- [첫 부팅](prod/init.sh.tftpl)에 SSM Agent를 활성화하고 [지정한 EBS](prod/mount-data.sh)의 연결을 최대 약 6분 기다린다. 미사용 디스크에만 전체 바이트가 0인지 확인한 후 ext4를 만든다. 새 디스크 30GB를 읽는 데 수 분이 걸릴 수 있다. 기존 ext4에서는 `postgres` 디렉토리가 있어야 한다.
- systemd가 UUID로 `/data`를 마운트하고 Docker 기동 전에 [EBS 일련번호](https://docs.aws.amazon.com/ebs/latest/userguide/identify-nvme-ebs-device.html)와 마운트 경로를 확인한다. 실패하면 SSM에서 `cloud-init status --long`, `journalctl -u data.mount -u docker`와 `lsblk -o PATH,SERIAL,FSTYPE,MOUNTPOINTS`로 원인을 확인한다. 빈 디렉토리를 만들거나 임의로 포맷하지 않는다.
- [데이터 Compose](../docker/compose.data.yml)에 `BATON_POSTGRES_DATA_DIR=/data/postgres`를 전달한다. [서버 역할](prod/iam.tf)은 `/baton/prod/` 아래 `BATON_POSTGRES_ADMIN_PASSWORD`, `BATON_DB_PASSWORD`, `BATON_REDIS_PASSWORD` 세 개만 읽는다. 운영자가 AWS 기본 SSM 키를 사용하는 표준 SecureString으로 별도 등록한다. Terraform에서 비밀번호를 생성하거나 조회하지 않는다.
- 실제 적용 후 SSM 접속, Docker와 Compose 버전, 외부 포트 차단, 재부팅 전후 같은 디스크와 테스트 데이터 유지, 잘못된 볼륨에서 Docker 시작 차단을 확인한다. 오류 시험은 폐기할 수 있는 테스트 데이터로만 한다. EBS 보존과 데이터 백업은 별도 절차다.
