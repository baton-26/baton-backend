# PostgreSQL 백업 전용 S3

기존 [운영 환경](../README.md)과 별도 상태 키 `prod/backup.tfstate`를 쓴다. 이 디렉터리의 대상은 서울 리전의 버킷 한 개와 그 설정, 기존 EC2 역할의 인라인 정책 한 개, 연결하지 않은 복구용 정책 한 개다. 서버 변경은 [백업 설치 절차](../../scripts/backup/README.md)를 따른다.

## 오프라인 검증

새 작업 폴더에서 다음 검사를 실행한다. 공급자 설치에는 네트워크 또는 로컬 미러가 필요하다. 테스트는 AWS 모의 공급자를 쓴다.

```bash
terraform init -backend=false -lockfile=readonly
terraform fmt -check -recursive
terraform validate
terraform test
```

## 실제 계획 검토

1. 보관 일수, 복구 목표, 예상 데이터 크기와 요청량을 정한다. `terraform.tfvars.json`에 `aws_account_id`(바톤 계정 번호 문자열)와 `retention_days`(정수)를 둔다. 실제 계정과 계획 파일은 Git 밖에 보관한다. 7일은 모의 시험 예시다.
2. 운영자 임시 인증의 계정과 서울 리전, 기본 작업 공간, 상태 버킷 설정과 `baton-prod-ec2` 역할을 대조한다. 같은 이름의 버킷·정책이 이미 있거나 기존 역할에 더 넓은 S3 권한이 있으면 먼저 검토한다.
3. 승인 후 아래 명령으로 계획을 확인한다. 초기 코드 기준 생성 대상은 Terraform 리소스 9개다. 기존 인스턴스, DNS, 네트워크, 데이터 디스크 교체는 없다. 실제 계획의 변경·삭제, 예상 비용과 권한을 확인하기 전에는 적용하지 않는다.

```bash
umask 077
terraform init -reconfigure -backend-config=../production.tfbackend -lockfile=readonly
terraform plan -out=review.tfplan
terraform show review.tfplan
```

## 접근과 보관

- 공개 접근과 ACL을 차단한다. 전송은 TLS, 저장은 SSE-S3, 버전 관리를 사용한다. [조건부 PUT](https://docs.aws.amazon.com/AmazonS3/latest/userguide/conditional-writes-enforce.html)을 요구하고 서버의 삭제와 수명 주기 변경을 차단한다. 관리자 변조까지 방지하는 Object Lock은 구성하지 않았다.
- 서버는 `postgres/v1/{base,dump,wal}/`에 새 객체를 쓴다. 중복 확인용 HEAD에는 `GetObject` 권한이 필요해 **WAL 본문도 읽을 수 있다**. 덤프와 기본 백업 읽기, 목록 조회, 삭제 권한은 서버에 부여하지 않는다. 별도 복구 정책은 승인된 격리 환경에만 한시 연결하고 작업 뒤 회수한다.
- 덤프와 기본 백업은 지정 일수, WAL은 이틀 더 유지한다. [S3 수명 주기](https://docs.aws.amazon.com/AmazonS3/latest/userguide/intro-lifecycle-rules.html)는 객체 단위다. 만료 경계에서 일부 조각이 먼저 사라질 수 있다. 이전 버전 만료는 전환 후 하루로 설정하며 실제 정리는 비동기다. 탈퇴 정보 삭제 기준과 여유 기간을 함께 검토한다.
- 비용 산정에는 저장량(압축 후 기본 백업과 덤프, WAL, 미완료 조각, 이전 버전), PUT·GET·LIST, 복구 환경의 컴퓨팅·디스크·전송을 포함한다. 보관 일수 변경과 재해 복구 후에는 실제 복원 가능한 구간을 다시 확인한다.
