# 서울 리전 EC2 배포 준비

[Docker 통합 환경](../docker/README.md)을 Ubuntu 24.04 LTS 한 대에 올리기 위한 구성이다. 이 단계에서 서버는 외부 요청을 받지 않는다. [GitHub 배포 권한](prod/deployment.tf)과 [서버 설치·배포 절차](../scripts/README.md)는 별도로 검토한다. [DNS 위임](dns/README.md)과 [HTTPS 검증](../scripts/https/README.md)을 분리한다.

| 디렉토리 | 관리 대상 |
| --- | --- |
| [bootstrap](bootstrap/state.tf) | 비공개 S3 상태 버킷, 암호화, 버전 관리, HTTPS 강제 및 [월 사용료 알림](bootstrap/budget.tf) |
| [prod](prod/compute.tf) | 서울 VPC, 고정 IP, EC2, 루트와 데이터 EBS, SSM 및 ECR 접근 권한, 앱별 비공개 저장소, GitHub OIDC, 앱별 역할과 SSM 배포 문서, [백엔드 백업 조회 역할](prod/backup-check.tf) |
| [dns](dns/main.tf) | Vercel 유지용 공개 영역과 서비스 레코드, 인증서 발급에 한정한 서버 역할 권한 |

## AWS 계정 없이 검증하기

저장소 루트에서 실행한다. Terraform 1.10 이상 2.0 미만과 Bash가 필요하다. 처음에는 공급자 다운로드를 위해 HashiCorp 레지스트리에 접속한다. 공급자 잠금 파일 세 개는 저장소에서 관리한다.

```sh
(
  set -eu
  cd infra/terraform
  terraform fmt -check -recursive -diff
  for dir in bootstrap prod dns; do
    terraform -chdir="$dir" init -backend=false -lockfile=readonly -input=false
    terraform -chdir="$dir" validate
    terraform -chdir="$dir" test
  done
)
```

[상태 저장소 테스트](bootstrap/tests/state.tftest.hcl), [서버·배포 권한 테스트](prod/tests/server.tftest.hcl)와 [DNS 테스트](dns/tests/dns.tftest.hcl)는 [모의 AWS 공급자](https://developer.hashicorp.com/terraform/language/tests/mocking)로 계획만 계산한다. 실제 계정의 권한, 가용 영역의 용량, AMI 존재 여부, 예산 메일 발송과 부팅 성공은 별도 확인이 필요하다.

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
3. 세 구성에 같은 `aws_account_id`를 명시한다. `bootstrap`에는 운영용 `budget_email`도 필요하다. 알림 주소가 상태에 저장되므로 상태 접근을 운영자에게만 허용한다. 로컬 설정은 `bootstrap`과 `prod`의 `terraform.tfvars`, `dns`의 `terraform.tfvars.json`에서 관리한다.
4. `prod`의 `ubuntu_ami_id`는 [Canonical의 공식 이미지 조회 방법](https://documentation.ubuntu.com/aws/aws-how-to/instances/find-ubuntu-images/)에 따라 서울 리전의 `/aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id`를 확인해 고정한다. 계정 소유자, 이미지 이름과 아키텍처도 구성에서 검사한다.

5. GitHub OIDC 공급자의 기존 등록 여부, 두 원본의 OIDC 주체와 역할 이름을 [배포 절차](../scripts/README.md)에서 먼저 확인한다. 서버 직접 설치와 자동 배포의 권한을 분리한다.

### 상태 저장소와 적용 순서

- **최초 한 번** · 기존 상태와 버킷 유무를 먼저 확인한다. 새 환경은 `infra/terraform`에서 `terraform -chdir=bootstrap init`으로 로컬 상태를 준비한다. 승인된 계획으로 버킷과 알림을 만든 뒤 상태를 S3로 옮긴다. 기존 환경에서는 로컬 상태로 다시 시작하지 않는다.
- **상태 이전** · `infra/terraform/production.tfbackend`에 아래 두 값을 채운다. `bucket`은 `bootstrap`의 `state_bucket` 출력값이다. [백엔드 예시](bootstrap/backend.tf.example)를 `bootstrap/backend.tf`로 복사하고 `infra/terraform`에서 `terraform -chdir=bootstrap init -migrate-state -backend-config=../production.tfbackend`를 실행한다. 이전한 상태와 버킷 버전을 확인한다.
- **후속 작업** · 새 체크아웃에서 기존 버킷을 쓸 때도 `bootstrap/backend.tf`를 먼저 복사한다. 각 디렉토리에서 `init -backend-config=../production.tfbackend`로 초기화한다. 세 [S3 백엔드](https://developer.hashicorp.com/terraform/language/backend/s3)는 각각 `bootstrap/terraform.tfstate`, `prod/terraform.tfstate`, `prod/dns.tfstate`에 저장하고 잠금 파일을 사용한다.
- **계획 검토** · 각 단계에서 `terraform plan -out=review.tfplan`으로 대상 계정과 생성·교체·삭제 내역을 검토한다. 서버 초기화 코드나 AMI 변경은 EC2를 교체할 수 있다. 상태와 실행 계획에는 민감한 값이 포함될 수 있으므로 공유하지 않는다.

```hcl
bucket              = "<state_bucket 출력값>"
allowed_account_ids = ["<바톤 계정 번호>"]
```

### 서버 기동과 DB 보호

- [네트워크](prod/network.tf)는 전용 VPC와 서브넷을 사용한다. 고정 IP를 먼저 연결하고 SSH와 웹 수신을 닫는다. [SSM](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager.html)으로 접속한다.
- [첫 부팅](prod/init.sh.tftpl)에 SSM Agent를 활성화하고 [지정한 EBS](prod/mount-data.sh)의 연결을 최대 약 6분 기다린다. 미사용 디스크에만 전체 바이트가 0인지 확인한 후 ext4를 만든다. 새 디스크 30GB를 읽는 데 수 분이 걸릴 수 있다. 기존 ext4에서는 `postgres` 디렉토리가 있어야 한다.
- systemd가 UUID로 `/data`를 마운트하고 Docker 기동 전에 [EBS 일련번호](https://docs.aws.amazon.com/ebs/latest/userguide/identify-nvme-ebs-device.html)와 마운트 경로를 확인한다. 실패하면 SSM에서 `cloud-init status --long`, `journalctl -u data.mount -u docker`와 `lsblk -o PATH,SERIAL,FSTYPE,MOUNTPOINTS`로 원인을 확인한다. 빈 디렉토리를 만들거나 임의로 포맷하지 않는다.
- [데이터 Compose](../docker/compose.data.yml)에 `BATON_POSTGRES_DATA_DIR=/data/postgres`를 전달한다. [서버 역할](prod/iam.tf)은 `/baton/prod/` 아래 DB·Redis 비밀번호 세 개에만 일괄 조회를 허용한다. JWT 서명 키와 SES 자격 증명은 개별 조회한다.
- [구글 로그인](../scripts/README.md#구글-로그인-운영)의 `allow_google_login_parameters`, [카카오 로그인](../scripts/README.md#카카오-로그인-운영)의 `allow_kakao_login_parameters`, [네이버 로그인](../scripts/README.md#네이버-로그인-운영)의 `allow_naver_login_parameters`는 각각 기본 `false`다. `true`로 설정한 제공자의 클라이언트 ID와 시크릿 두 경로에만 `ssm:GetParameter`를 추가한다. 운영자가 표준 SecureString으로 별도 등록한다. Terraform에서 비밀값을 생성하거나 조회하지 않는다.
- 실제 적용 후 SSM 접속, Docker와 Compose 버전, 외부 포트 차단, 재부팅 전후 같은 디스크와 테스트 데이터 유지, 잘못된 볼륨에서 Docker 시작 차단을 확인한다. 오류 시험은 폐기할 수 있는 테스트 데이터로만 한다. EBS 보존과 데이터 백업은 별도 절차다.

### 첫 부팅에서 전체 0 검사가 실패한 경우

[AWS의 EBS 데이터 보호 설명](https://docs.aws.amazon.com/ebs/latest/userguide/data-protection.html)에 따르면 사용한 적이 없는 EBS에서도 0이나 암호학적 의사난수가 읽힐 수 있다. 바이트 패턴, 파일시스템 서명 부재, 현재 연결의 쓰기 횟수만으로는 새 디스크임을 증명할 수 없다. 기존 디스크의 데이터 보호를 위해 자동 부팅 검사는 그대로 둔다.

**최초 생성 직후만 사용한다.** 운영자가 당시 적용한 계획과 생성·연결 이력을 보고, 해당 볼륨이 한 번도 사용되거나 재연결되지 않은 새 데이터 EBS임을 직접 확인한다. 스냅샷 복원, 서버 교체, 재부팅, 기존 데이터 수습이나 출처가 불분명한 경우에는 중단한다. 검사를 통과시키기 위해 시간, 서명, 상태 파일을 바꾸거나 새 계획을 만들지 않는다.

1. 검토한 체크아웃에서 원격 상태와 로컬 `prod/review.tfplan`을 그대로 사용한다. AWS CLI v2에 운영자 임시 인증을 준비하고, `aws sts get-caller-identity`로 계정을 대조한다. 로컬에 Bash, Terraform, jq 1.6 이상, shasum이 필요하다. 별도의 EC2 역할 권한을 추가하지 않는다.
2. 저장소 루트에서 아래 검사를 실행한다. [운영자 스크립트](prod/recover-volume.sh)는 서울 리전의 계정, 최초 생성 계획, 현재 Terraform 출력, 연결 대상과 스냅샷 유무를 확인한다. 이 절차는 **계획 생성 후 1시간 이내**로 제한한다. [서버 검사](prod/prepare-new-disk.sh)는 SSM으로 현재 부팅의 실패 로그, 초기화 스크립트 해시, NVMe 일련번호, 파티션·서명·마운트·기록 흔적을 점검한다. `check`는 디스크에 데이터를 쓰지 않는다.

```sh
bash infra/terraform/prod/recover-volume.sh check
```

3. 결과의 인스턴스와 볼륨을 생성 기록과 대조한다. **해당 볼륨의 데이터를 지울 수 있는 일회성 작업**이므로 대상과 승인을 재확인한 뒤에만 아래 두 인자를 실제 검사 결과로 바꾼다. 초기화는 같은 부팅에서만 실행한다. 모든 검사를 다시 거쳐 빈 `postgres` 디렉터리를 가진 ext4를 만들고 원래 부팅 절차를 이어간다.

```sh
bash infra/terraform/prod/recover-volume.sh initialize '<승인한 EBS ID>' '<검사한 부팅 ID>'
```

4. 응답이 늦으면 출력된 명령 ID로 SSM Run Command에서 결과를 확인한다. **초기화를 반복하지 않는다.** ext4 생성 후에는 `/var/log/baton-stage4-init.log`, `findmnt /data`, `journalctl -u data.mount -u docker`로 실패 지점을 확인해 남은 작업만 처리한다. 원본 스크립트를 수동 실행해도 첫 부팅 실패 기록은 남는다.
5. `/usr/local/sbin/baton-data check '<EBS ID>'`, `systemctl is-active data.mount docker`, `docker compose version`을 확인한다. 앱을 배포하기 전에 재부팅해 `cloud-init status --long`, 동일한 마운트 UUID, 임시 파일 체크섬, Docker와 SSM 자동 기동을 검증한다. 확인한 임시 파일만 정리한다.

#### 보조 절차 테스트

[로컬 검사](prod/tests/check-recovery.sh)는 AWS와 Terraform의 응답을 대체한다. [서버 검사](prod/tests/check-new-disk.sh)는 실제 장치 접근 없이 메모리 파일에서만 난수, ext4 생성, 기존 디스크 거부를 시험한다. 앞의 디스크 테스트와 동일한 로컬 이미지를 사용한다.

```sh
bash infra/terraform/prod/tests/check-recovery.sh
docker run --rm --pull=never --network none --cap-drop ALL \
  --security-opt no-new-privileges --read-only --user 0:0 \
  --tmpfs /tmp:rw,noexec,nosuid,size=64m \
  --mount "type=bind,source=$PWD/infra/terraform/prod/prepare-new-disk.sh,target=/check/prepare-new-disk.sh,readonly" \
  --mount "type=bind,source=$PWD/infra/terraform/prod/tests/check-new-disk.sh,target=/check/check-new-disk.sh,readonly" \
  --entrypoint /bin/bash baton-back:stage3 /check/check-new-disk.sh
```
