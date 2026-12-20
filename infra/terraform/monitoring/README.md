# 7-2 운영 감시와 문자 알림

서울 리전에서 `prod/monitoring.tfstate`를 별도로 관리한다. 기존 서버 역할에 지표와 요약 로그를 쓸 권한만 추가한다. 운영자 전화번호는 Terraform 입력, 상태, 출력, Lambda 환경변수에 넣지 않는다. 코드 병합과 운영 적용은 별개다.

```text
EC2 기본 지표 ─┐
서버 수집기 ──┴→ CloudWatch 경보 → SNS …-events → Lambda → SNS …-sms → 운영자 휴대전화
            └→ CloudWatch Logs의 1분 요약
```

경보 원문에는 내부 식별자와 조건이 포함될 수 있다. 경보 토픽은 지정된 경보와 Lambda만 연결한다. Lambda가 계정·토픽·경보 ARN·시각을 대조하고 허용된 이름과 한국 시각으로 문자를 만든다. 발송 토픽에는 이 역할만 게시하고 SMS만 구독한다. EC2 역할에는 문자 권한이 없다.

## 로컬 검증

저장소 루트에서 실행한다. AWS 공급자는 잠금 파일을 따르고 테스트는 모의 공급자만 사용한다. **초기화·검증·계획 전에** 현재 소스로 배포 파일을 만든다. 빌드 폴더는 Git에서 제외되며 소스가 바뀌면 ZIP 경로도 바뀐다.

```bash
python3 -B infra/scripts/monitoring/package_lambda.py
terraform -chdir=infra/terraform/monitoring init -backend=false -lockfile=readonly
terraform -chdir=infra/terraform/monitoring fmt -check -recursive
terraform -chdir=infra/terraform/monitoring validate
terraform -chdir=infra/terraform/monitoring test
```

## 운영 반영 순서

1. 바톤 계정과 서울의 기존 운영 EC2 ID, 역할 `baton-prod-ec2`, 상태 버킷, 기본 작업 공간을 대조한다. 다른 시스템과 경보·로그 그룹·토픽 이름이 겹치거나 기존 역할에 광범위한 게시 권한이 있으면 먼저 검토한다. [SNS 문자 설정](https://docs.aws.amazon.com/sns/latest/dg/sms_preferences.html)에서 한국 발송 가능 여부, 발신 자격, 잔여 한도, 국가 제한과 요금을 확인한다.
2. 이 디렉터리의 Git 제외 파일 `terraform.tfvars.json`에 `aws_account_id`와 `instance_id`만 넣는다. `enable_sms` 기본값은 false다. 원격 상태에 접근할 권한을 확인한 뒤 아래 명령으로 변경 내역을 검토한다. 코드상 최초 구성은 경보 22개, SNS 토픽 2개와 정책 2개·구독 1개, Lambda 함수·비동기 설정·호출 권한, IAM 역할 1개·인라인 정책 2개, 로그 그룹 2개·스트림 1개다. 실제 계획에서 비용과 권한을 대조하고 승인된 계획만 적용한다. EC2 교체·DB 재시작·DNS 변경은 필요 없다.

```bash
umask 077
terraform init -reconfigure -backend-config=../production.tfbackend -lockfile=readonly
terraform plan -out=review.tfplan
terraform show review.tfplan
```

3. [서버 수집기를 설치](../../scripts/monitoring/README.md)한다. 지표와 로그가 도착하는지, 경보가 정상으로 수렴하는지 확인한다. 최초 HTTPS 준비 전에는 TlsDays가 판정 대기 상태여도 된다. 초기부터 ALARM인 항목은 먼저 해결한다. 이미 발생한 경보는 발송을 켜도 자동 재통지되지 않는다.
4. **운영자가 직접** 서울 SNS의 [SMS 샌드박스](https://docs.aws.amazon.com/sns/latest/dg/sns-sms-sandbox.html) 여부를 확인한다. 샌드박스에서는 수신번호를 등록하고 본인 휴대전화의 인증 코드를 AWS에 입력한다. 승인된 번호를 [구독 생성](https://docs.aws.amazon.com/sns/latest/dg/sms_sending-overview.html) 화면에서 `baton-prod-ops-sms` 토픽의 SMS 엔드포인트로 등록한다. 한국은 +82 뒤에 맨 앞 0을 뺀 번호를 쓴다. 번호·인증 코드·구독 화면은 PR, 채팅, Notion에 남기지 않는다. 번호 조회·구독 변경 권한은 운영 담당자에게만 준다.
5. 수신자와 실제 문자 발송 비용을 승인받은 뒤 `enable_sms=true`로 새 계획을 검토·반영한다. **시험 예고 후** 정상인 `baton-prod-ops-WebHealthy` 경보에만 [SetAlarmState](https://docs.aws.amazon.com/AmazonCloudWatch/latest/APIReference/API_SetAlarmState.html)로 시험 상태 ALARM을 한 번 지정한다. 실제 서버는 내리지 않는다. 다음 지표로 OK가 되는지 확인한다. 경보 이력, Lambda 실행 결과, 휴대전화의 장애·복구 두 문자를 함께 확인한다. 시험 문구도 실제 장애와 같은 형태다. 발송 API가 성공해도 단말 수신은 별도 확인이다.
6. 실패하거나 잘못된 번호로 전송될 가능성이 있으면 즉시 해당 구독을 해제한다. `enable_sms=false`로 경보 동작과 Lambda 발송을 모두 끄고 재검토한다. 이미 통신사에 전달된 문자는 회수할 수 없다. 서버 수집기를 중단할 때는 누락 경보부터 조치한다. 기존 리소스는 보존한다.

## 알림 운영과 비용

- 최초 정상 판정은 생략한다. 장애 진입과 장애에서 정상으로 바뀔 때만 보낸다. 예시는 `[바톤 장애] DB 백업 검사 12/21 03:12 KST`다. 원문·URL·개인정보를 포함하지 않는다. 각 본문은 [UCS-2 70자 한도](https://docs.aws.amazon.com/sns/latest/api/API_Publish.html) 안에 둔다.
- 같은 Lambda 실행 환경에서는 이전 시각과 중복 전환을 걸러 낸다. SNS 표준 토픽 및 서로 다른 실행 환경에서 중복·순서 역전이 가능하다. 15분 초과 이벤트는 실패 처리한다. SMS 수신 실패를 같은 경로로 무한 재전송하지 않는다. `DeliveryFunction`, `DeliveryEvents`, `DeliverySms`는 콘솔 점검용이다. 통신사 거부, 한도 소진이나 구독 누락은 휴대전화로 알릴 수 없으므로 주기적인 실수신 확인이 필요하다.
- 로그는 14일 보관한다. [서울 CloudWatch 요금](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonCloudWatch/current/ap-northeast-2/index.json) 기준 HTTPS 활성화 후 사용자 지정 지표 16개 × 월 0.30달러, 표준 경보 22개 × 월 0.10달러, 730시간 동안 PutMetricData 43,800회 × 0.01달러/1,000회로 약 7.44달러다. [국내 문자 요금](https://aws.amazon.com/end-user-messaging/pricing/)은 확인 시점 구간당 0.02414달러로 20구간에 약 0.48달러다. 세금·무료 한도·크레딧 적용 전 예시이며 로그·SNS·Lambda 사용료와 발송량, 통신 요율에 따라 달라진다. 월 한도는 계정 공통 설정이므로 이 구성에서 변경하지 않는다.
