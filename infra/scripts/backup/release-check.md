# 백엔드 배포 전 PostgreSQL 백업 검사

[배포 PR](../../../.github/workflows/release-backup.yml)과 [Release CD](../../../.github/workflows/cd.yml)가 같은 [검사](../../../.github/actions/check-backup/action.yml)를 각각 실행한다. 코드만 병합하면 운영 설정이 준비되지 않아 검사가 실패할 수 있다. 첫 배포 전에 아래 설정을 마친다.

## 통과 기준

[서버의 백업 검사](server.py)와 [매분 실행되는 수집기](../monitoring/collector.py)가 만든 서울 리전 `Baton/Production` 지표를 읽는다. 원본 데이터나 백업 파일은 가져오지 않는다.

| CloudWatch 지표 | 값이 1이 되기 위한 조건 |
|---|---|
| `BackupHealthy` | 기본 백업과 덤프가 각각 26시간 안에 성공했다. 두 예약 작업과 상태 검사 타이머가 실행 중이고 최근 서버 검사를 통과했다. 이 검사는 미해결 실패, WAL 적체와 디스크 여유도 확인한다. |
| `WalHealthy` | WAL 전송기가 실행 중이고 생존 기록이 120초 이내다. 변경이 없는 DB에서도 검사한다. |
| `CollectorHealthy` | 수집 작업이 오류 없이 끝났다. 백업 외의 지표 수집이나 요약 로그 전송 실패도 영향을 준다. |

[검사 스크립트](check_release.py)는 `InstanceId`가 일치하는 최근 10분의 1분 단위 최솟값을 조회한다. **세 지표의 최신 관측 분이 같고, 조회 완료 시점 기준 3분 이내이며, 값이 모두 1이어야 한다.** 한 분 안에 0과 1이 모두 있으면 해당 분은 실패다. 부분 응답, 누락, 미래 시각, 조회 오류도 실패다. 실행 요약의 한국 시각은 지표 집계 시각이다. 개별 백업의 완료 시각은 서버에서 확인한다. 실제 복구 가능성은 [격리 복원 훈련](README.md)으로 따로 점검한다.

## 최초 적용 순서

1. 운영자가 [감시 절차](../monitoring/README.md)에 따라 대상 EC2의 세 지표와 관측 시각을 대조한다. 필요하면 기존 지표 조회 권한으로 저장소 루트에서 `BATON_INSTANCE_ID`를 지정하고 `python3 -I -B infra/scripts/backup/check_release.py`를 실행한다. GitHub에 AWS 키를 저장하지 않는다.
2. 승인된 커밋에서 [운영 Terraform 절차](../../terraform/README.md)로 계획을 확인한다. 기존 구성 대비 [역할 및 인라인 정책](../../terraform/prod/backup-check.tf) 각 1개와 출력값이 추가된다. 기존 배포 역할, OIDC 공급자, 서버·저장소의 교체나 삭제가 보이면 중단한다. 운영자 승인 후에만 적용한다.
3. 원본 백엔드 저장소의 Actions 변수 `BATON_BACKUP_CHECK_ROLE_ARN`에 출력 `backup_check_role_arn`을 등록한다. 기존 `BATON_INSTANCE_ID`와 같은 서버인지 확인한다. 기존 `BATON_DEPLOY_ROLE_ARN`은 유지한다.
4. 검사 코드가 원본 `develop`에 들어간 뒤 `develop` → `release` PR에서 실행한다. 기존 PR이면 최신 커밋으로 검사가 실행됐는지 확인한다. GitHub Actions 실행 요약의 세 지표와 시간을 CloudWatch와 비교한다.
5. **처음 성공한 검사 이름을 확인한 후** 원본 `release` Ruleset에 GitHub Actions의 `release-backup`을 필수 상태 검사로 추가한다. 기존 빌드 검사는 유지한다. 일반 개발 PR에서는 AWS에 접속하지 않으므로 `develop`에 이 필수 검사를 추가하지 않는다. 실제 배포 없이 격리한 시험 환경에서 실패·건너뜀 시 병합 및 SSM 실행이 차단되는지 확인한다. 운영 백업이나 수집기를 중단해 시험하지 않는다.
6. 담당자가 Create a merge commit으로 병합하면 CD가 이미지 게시 후 **같은 배포 작업 안에서** 새로 검사한다. 실패 시 ECR 이미지는 남을 수 있지만 SSM 배포 명령은 보내지 않는다. 통과 후에는 서버에서 [마이그레이션 이력과 인덱스](../README.md#운영-db-마이그레이션-검증)를 검사하고 Actions가 해당 커밋의 결과를 확인한다.

## 권한과 실패 대응

- [재사용 워크플로](../../../.github/workflows/backup-health.yml)는 원본 저장소 사이의 `develop` → `release` PR만 처리한다. 보호된 `develop`을 읽고 PR의 최신 SHA와 대조한다. 포크의 파일이나 PR 병합본을 조회 역할로 실행하지 않는다. 최종 검사는 [건너뛴 작업](https://docs.github.com/en/pull-requests/collaborating-with-pull-requests/collaborating-on-repositories-with-code-quality-features/troubleshooting-required-status-checks)에도 실행하며, 성공 결과와 명시적인 통과 값이 모두 필요하다.
- 조회 역할은 [GitHub OIDC 주체](https://docs.github.com/en/actions/reference/security/oidc)와 [AWS의 재사용 워크플로 조건](https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_policies_iam-condition-keys.html)을 함께 사용한다. PR에는 원본의 PR 주체, PR 병합 참조와 `backup-health.yml@refs/heads/develop`이 모두 필요하다. CD는 원본 백엔드의 `release` 주체만 허용한다. 역할을 인수하지 못하면 실제 주체 형식과 저장소 변수를 확인한다. 전체 PR에 권한을 열지 않는다.
- 권한은 서울의 [CloudWatch GetMetricData](https://docs.aws.amazon.com/service-authorization/latest/reference/list_cloudwatch.html) 하나로 제한한다. 이 API로 일반 사용자 지정 지표 세 개에만 IAM 조회 범위를 고정할 수 없어 같은 리전의 다른 지표도 조회할 수 있다. 조회 역할에는 S3·SSM·ECR 권한이 없다. CD에서 이 역할의 임시 자격은 지표 조회 단계에만 전달한다.
- 지표가 누락되거나 오래됐으면 수집기와 서버 타이머를 먼저 확인한다. 값이 0이면 해당 [백업 실패 대응](README.md) 및 [감시 절차](../monitoring/README.md)를 따른다. 새 정상값 도착 후 최신 커밋에서 **Re-run all jobs**를 실행한다. CD 재시도는 동일 이미지가 있어도 백업 상태를 다시 조회한다.
- 검사 코드 문제라면 배포를 보류하고 수정 PR로 복구한다. 자동 검사 자체를 되돌려야 하면 별도 승인과 수동 백업 확인 후 보호 규칙과 워크플로 변경을 함께 검토한다. 사용 중인 조회 역할·변수를 먼저 제거하면 재실행도 실패한다. 정기 백업, WAL 전송 및 데이터 볼륨은 그대로 둔다.

## AWS 연결 없이 검사

저장소 루트에서 아래 명령과 [Terraform 모의 검사](../../terraform/README.md)를 실행한다. 이 검사는 운영 지표나 실제 OIDC 권한을 확인하지 않는다.

```sh
python3 -B infra/scripts/backup/test_backup.py
python3 -B infra/scripts/monitoring/test_collector.py
python3 -B infra/scripts/backup/test_check_release.py
```
