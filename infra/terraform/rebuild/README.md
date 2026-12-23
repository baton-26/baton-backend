# 7-4-4 AWS 보안 점검과 서버 재구축 훈련

운영 EC2와 데이터 디스크를 함께 잃었다고 가정한다. 운영 서버는 그대로 두고 서울 리전의 새 VPC에서 한 대만 만든다. 준비한 서버에 실제 트래픽을 보내지 않는다. 실행 시 EC2, EBS, 공인 IPv4 사용 시간과 S3 요청 등에 따라 비용이 발생한다.

| 항목 | 구성과 이유 |
| --- | --- |
| 서버 | Canonical Ubuntu 24.04, t3.medium 한 대. 운영과 같은 크기로 설치 시간과 복구 가능 여부를 확인한다. |
| 디스크 | 암호화 gp3 20 GiB와 30 GiB. 두 디스크 모두 종료 시 삭제한다. 원본 볼륨과 스냅샷은 연결하지 않는다. |
| 네트워크 | 외부 수신 규칙 없음. 발신 TCP 80·443과 임시 공인 IPv4로 패키지, 이미지, S3, SSM에 접근한다. 웹 요청은 서버 내부에서만 보낸다. |
| 데이터 | 물리 복원은 네트워크 없는 PostgreSQL 컨테이너에서 진행한다. 앱에서는 구조와 공개 데이터만 사용하고 SES는 끈다. |
| 종료 | 부팅 스크립트에서 55분 뒤 전원 종료를 예약한다. 인스턴스 종료 동작은 terminate다. 아래의 직접 정리와 잔여 자원 확인을 수행한다. |

## 1. 사전 확인

[로컬 복구 시험](../../scripts/README.md#7-4-4-재구축-예행연습)을 먼저 진행한다. 별도 작업 폴더에서 로컬 Terraform 상태를 쓴다. 운영 백엔드나 작업 중인 상태 파일을 복사하지 않는다. Terraform 1.10 이상, Python 3.10 이상, AWS CLI v2가 필요하다.

관리자는 훈련 범위와 만료 시간을 정한 뒤 두 가지 권한을 분리한다.

- 작업자에게는 보안 설정 조회, 이번 훈련에 한정한 생성·정리와 대상 서버의 SSM 명령 권한을 부여한다. 인스턴스에 대한 `ec2:ModifyInstanceAttribute`도 이번 실행 태그로 제한한다. 운영 관리 명령과 운영 비밀값 조회는 필요하지 않다.
- EC2 역할의 권한 상한과 실제 연결 정책을 모두 `BatonRebuildHost<run_id>`로 제한한다. 이 정책은 관리자 세션에서 미리 만들며 SSM 통신, 두 앱의 ECR 이미지 읽기, 백업 버킷의 `postgres/v1/base/`와 `postgres/v1/wal/` 목록·객체 읽기만 허용한다. 정책은 훈련 후 삭제한다. 작업자의 역할 생성에는 이 권한 상한을 강제하고 역할 전달은 해당 역할과 EC2로만 제한한다.
- 운영 백업은 AWS의 임시 서버에서만 읽는다. 개인 PC에는 AWS 메타데이터와 검증 수치만 남긴다.

저장소 루트에서 승인된 계정 번호, 서울 AMI ID, 두 ECR release 태그를 환경 변수로 지정한다. 계정·지역·두 저장소와 이미지 출처를 확인한다. 작업 전 상태가 비어 있어야 한다.

```bash
set -eu
umask 077
export AWS_PROFILE=baton AWS_REGION=ap-northeast-2 AWS_PAGER=""
export TF_VAR_run_id=$(openssl rand -hex 4)
export TF_VAR_aws_account_id="${ACCOUNT_ID:?}"
export TF_VAR_ubuntu_ami_id="${UBUNTU_AMI:?}"
tf=infra/terraform/rebuild
terraform -chdir="$tf" init
terraform -chdir="$tf" validate
terraform -chdir="$tf" test
python3 -B infra/scripts/tests/rebuild/audit.py
terraform -chdir="$tf" plan -out=rebuild.tfplan
terraform -chdir="$tf" show rebuild.tfplan
```

[운영 점검](../../scripts/tests/rebuild/audit.py)은 공개 전 기준이다. 운영 인바운드 0개, IMDSv2, SSH 키, EBS 유지 설정, 루트와 작업자 MFA·장기 키, release 신뢰 조건과 배포 문서 범위, S3 설정, ECR과 필수 SecureString 유형, 경보 22개와 최근 표본을 검사한다. 문자 경로 자체를 살피는 3개 경보는 중복 발송을 막기 위해 동작을 끈다. 보관 기간 7·7·9일과 공개 범위가 바뀌면 사전에 점검 기준을 갱신한다. 단일 정책 검사는 모든 권한의 합산 평가나 외부 침투 시험을 대신하지 않는다.

## 2. 적용과 복구

생성 10개, 변경·삭제 0개인지 확인한다. 네트워크 6개, 역할·정책 연결·인스턴스 프로필과 서버 1개가 대상이다. 디스크 두 개는 서버에 포함된다. 정책 원본은 계획 외부에서 관리한다. 오류가 나도 부분 생성될 수 있으므로 정리 절차를 생략하지 않는다.

```bash
incident=$(date -u +%s)
terraform -chdir="$tf" apply rebuild.tfplan
terraform -chdir="$tf" output target
```

서버가 SSM 온라인 상태가 된 후 다음 명령을 실행한다. 생성 전 기록한 시각과 이번 실행 ID를 유지한다. 새 디스크를 한 번만 초기화하므로 중간 실패 시 같은 디스크를 재초기화하지 않는다.

```bash
python3 -B infra/scripts/tests/rebuild/exercise_aws.py \
  --run "$TF_VAR_run_id" --incident "$incident" \
  --backend "${BACKEND_SHA:?}" --frontend "${FRONTEND_SHA:?}"
```

1. Terraform 출력과 실제 계정, 태그, 주소, 보안 그룹, 볼륨 연결을 대조한다. 장치 일련번호·쓰기 이력과 파일시스템이 없는 새 장치인지 다시 확인한 후 사용한다.
2. 장애와 같은 초 이후에 올라온 S3 객체는 제외한다. 기본 백업의 체크섬과 `pg_verifybackup`, 연속된 WAL의 해시·압축·크기를 검증한다. 복구한 PostgreSQL은 읽기 전용 대기 상태로 유지한 채 마지막 WAL의 재생 위치를 검사한다.
3. 원본 복원 컨테이너를 제거하고 새 DB에는 스키마, Flyway 이력과 지역표만 넣는다. 나머지 테이블과 Redis가 비었는지 확인한 뒤 가상 원장·강사로 웹과 API를 검사한다.
4. `REBUILD_WEB_OK`와 `REBUILD_CLEAN_OK`를 확인한다. `elapsed_s`는 생성 시작부터 내부 검사와 컨테이너 정리까지 걸린 시간이다. 장애 인지·승인, 실제 회원 데이터로 앱 기동, 인증서 발급, DNS 전환, 외부 접속은 측정 범위 밖이다. `upload_gap_s`는 마지막 WAL 업로드 시각과의 차이이며 `last_transaction_gap_s`는 마지막으로 재생한 트랜잭션과의 시차다. 쓰기가 없었던 시간도 포함될 수 있어 이 값으로 실제 손실량이나 RPO 달성을 확정하지 않는다.

## 3. 성공·실패 모두 정리

계정, 실행 태그, VPC와 두 볼륨 ID를 보안이 유지되는 작업 환경에 잠시 보관한다. 정리 계획에 이번 훈련 리소스만 포함된 것을 확인하고 적용한다.

```bash
terraform -chdir="$tf" plan -destroy -out=cleanup.tfplan
terraform -chdir="$tf" show cleanup.tfplan
terraform -chdir="$tf" apply cleanup.tfplan
terraform -chdir="$tf" state list
```

AWS에서 인스턴스 종료, 두 볼륨 삭제, VPC와 연결된 인터페이스·서브넷·라우팅 표·게이트웨이·보안 그룹 제거, 역할·프로필 제거를 확인한다. 부분 생성이나 상태 기록 실패에 대비해 `RebuildRun=baton-rebuild-<run_id>` 태그로도 대조한다. 운영 상태를 재확인하고 작업자의 한시 권한과 임시 관리형 정책을 회수·삭제한다. 정리 결과와 미검증 항목을 기록한 후 이번 훈련의 로컬 계획·상태와 로그를 안전하게 폐기한다.
