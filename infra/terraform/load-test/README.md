# 7-4-3 임시 EC2 부하 시험

새로운 일회용 작업 폴더에서 진행한다. 이 디렉터리는 로컬 상태를 쓰며 운영 백엔드, DNS, 인증서, 백업, DB를 사용하지 않는다. 서울의 별도 VPC에서 같은 가용 영역에 두 서버를 만든다.

| 역할 | 사양 | 접근 |
| --- | --- | --- |
| 대상 | t3.medium, 암호화 gp3 20GB + 30GB | 실행기 사설 IP에서 TCP 18443만 수신. SSM과 두 앱의 ECR 읽기 |
| 실행기 | t3.small, 암호화 gp3 10GB | 수신 없음. SSM 관리 채널과 k6 2.3.0 |

일반 공인 IPv4는 설치와 SSM 연결에 쓰고 SSH는 열지 않는다. 각 서버는 부팅 시 55분 후 전원 종료를 예약한다. OS가 종료되면 인스턴스와 세 디스크를 삭제하도록 설정했다. 부팅 실패나 네트워크·IAM 정리까지 보장하지 않으므로 반드시 직접 정리 결과를 확인한다.

## 사전 검증

[로컬 시험](../../scripts/README.md#7-4-3-k6-부하-시험)을 먼저 실행한다. Terraform, AWS CLI v2, Python 3.10 이상이 필요하다. 아래 명령은 백엔드 저장소 루트에서 실행한다. 바톤 전용 임시 인증과 검토한 계정 번호, Ubuntu AMI, 양쪽 release 커밋 SHA를 준비한다.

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
terraform -chdir="$tf" plan -out=load.tfplan
terraform -chdir="$tf" show load.tfplan
```

예상 계획은 VPC·서브넷·인터넷 게이트웨이·라우팅 표·연결 각 1개, 보안 그룹 2개, 역할·인라인 정책·인스턴스 프로필 각 2개, EC2 2개로 15개 추가다. IPv4와 디스크는 EC2에 포함한다. 기존 변경·삭제나 별도 유료 항목이 있으면 적용하지 않는다.

역할 생성을 한시적으로 위임할 때는 계획 전에 관리자가 제한한 시험용 권한 경계 ARN을 `TF_VAR_runtime_boundary_arn`으로 지정한다. 생성 권한에도 `iam:PermissionsBoundary` 조건을 걸고 두 역할의 계획에서 동일한 값을 확인한다. 실행기가 SSM 채널만, 대상은 여기에 두 앱 ECR 읽기만 쓸 수 있도록 상한을 정한다. 시험 역할을 먼저 제거한 뒤 임시 권한과 경계 정책을 정리한다.

Terraform 실행자에게는 시험 서버 생성과 정리에 더해 이번 `LoadRun` 태그가 붙은 인스턴스의 `ec2:ModifyInstanceAttribute` 권한이 필요하다. 공급자는 생성 요청 후 종료 동작을 다시 설정할 수 있다. 이때 권한 오류가 나도 두 서버가 과금 중일 수 있다. 재적용하기 전에 EC2에서 실제 종료 동작, 디스크 연결, 자동 삭제 여부를 확인한다. 설정이 맞는 경우에만 해당 시험 상태를 새로 읽고 교체 표시를 해제한 뒤 변경이 없는지 확인한다.

## 회원 화면 관찰

Ubuntu 24.04 최소 이미지에서는 Playwright 자체가 `libatomic.so.1`을 사용한다. `libatomic1`을 먼저 설치하고 실행기 버전을 확인한 뒤 Chromium 설치를 시작한다. 브라우저 설치에 실패해도 별도 k6 결과는 남을 수 있다. 출력에서 두 역할과 두 웹 조합이 모두 있고 `incomplete`가 없는지 확인한다.

8-3과 8-4를 연속 실행할 때만 아래 `exercise.py` 명령에 `--browser`를 추가한다. 실행기 한 대에서만 임시 Python 환경과 Chromium을 설치하고 부하 시험 전에 [브라우저 검사](../../scripts/tests/load/browser.py)를 수행한다. 설치와 실행 시간도 55분 안에 포함한다. 이 옵션을 생략하면 외부 웹을 요청하지 않는다.

- 시작 전 Vercel의 운영 배포와 두 ECR 이미지가 고정한 release와 같은지 확인한다. 웹을 전환한 뒤에는 실행하지 않는다. 공개 사이트에 k6를 연결하지 않는다. [Vercel 기준](https://vercel.com/docs/production-checklist#load-testing)에 따라 동시 접속, 반복 부하나 자동 재시도를 하지 않는다.
- 원장과 강사 각각 한 명의 화면을 순차로 연다. 루프백 프록시가 HTML·정적 파일을 해당 프론트에서 읽고, 로그인·업무 API는 항상 격리 서버에만 보낸다. 웹에는 쿠키 존재 여부만 알려 준다. 실제 회원과 운영 DB를 사용하지 않는다. 알림함, 실제 가입, 메일 발송, 응답 제출과 일정 확정은 측정하지 않는다.
- 새 브라우저 컨텍스트에서 로그인 페이지가 보이는 시간, 로그인 클릭부터 실제 추천 표시까지, 업무 화면 이동부터 가상 회원 자료 표시까지, 추천함 재방문을 구분한다. 요청 실패나 빈 화면은 미측정으로 남긴다. 두 프론트의 동일 역할·동일 단계만 짝지어 본다. 이 조건은 서울 실행기의 중계 비용을 포함하고 일반 사용자의 인터넷·실제 Vercel API 경로를 재현하지 않는다. 단일 관찰값에 통계적 향상률을 부여하지 않는다.

## 실행과 정리

비용과 권한이 승인된 경우에만 계획을 적용한다. 두 인스턴스가 SSM에서 온라인이 되면 실행한다. `BACKEND_SHA`와 `FRONTEND_SHA`는 ECR에 있는 40자리 태그다.

```bash
terraform -chdir="$tf" apply load.tfplan
terraform -chdir="$tf" output instances
python3 -B infra/scripts/tests/load/exercise.py --run "$TF_VAR_run_id" \
    --backend "$BACKEND_SHA" --frontend "$FRONTEND_SHA"
```

[실행기](../../scripts/tests/load/exercise.py)는 이번 상태와 AWS의 인스턴스 태그, 사설 주소, 스냅샷 출처가 없는 새 30GB EBS의 연결을 대조한다. SSM으로 허용 목록의 코드만 전달한다. 대상에서 실제 디스크 일련번호와 미사용 여부를 확인한 뒤 처음 한 번만 ext4를 만든다. 다시 포맷하지 않는다. 앱 비밀값은 대상에서 새로 생성한다. 시험용 CA 공개 인증서만 실행기로 넘긴다.

Linux에서 PostgreSQL 18이 시작 직후 권한 오류로 종료되면 시험용 마운트 지점과 실제 데이터 폴더를 구분한다. 새 빈 마운트 지점만 운영과 같이 0755로 준비한다. 바깥 시험 폴더와 내부 데이터 폴더는 0700을 유지한다. 기존 경로 전체의 권한을 재귀적으로 바꾸지 않는다.

준비 실패, 조기 종료, 측정 완료 모두 다음 절차를 수행한다. 실행 식별자, 인스턴스·디스크 ID를 먼저 보관한다. 정리 계획의 모든 삭제 대상이 이번 실행에 속하는지 확인한 뒤 적용한다.

```bash
terraform -chdir="$tf" plan -destroy -out=cleanup.tfplan
terraform -chdir="$tf" show cleanup.tfplan
terraform -chdir="$tf" apply cleanup.tfplan
terraform -chdir="$tf" state list
```

상태가 비어 있고 AWS에서 해당 인스턴스가 종료됐는지 확인한다. `LoadRun=baton-load-<실행 식별자>` 기준으로 EBS·보안 그룹·VPC·서브넷·라우팅 표·게이트웨이와 두 IAM 역할·프로필이 남지 않았는지 확인한다. 삭제 전파가 늦으면 다시 확인한다. 한시 권한을 회수하고 이번 상태·계획 파일은 유출되지 않도록 정리한다.
