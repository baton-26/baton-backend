# EC2 감시 수집기와 장애 문자

[모니터링 전용 Terraform](../../terraform/monitoring/README.md)의 알림은 최초 설치 때 꺼 둔다. EC2의 AWS CLI v2·Python 3·Docker·curl과 [7-1 백업](../backup/README.md) 검사를 이용한다. 수집기는 DB에 접속하지 않는다. 서비스와 타이머는 앱 배포와 독립적이다.

## Blue-Green 전환 시 수집 기준

기존 Nginx는 계속 `backend`, `frontend`를 감시한다. [새 프록시](../bluegreen/README.md)에서는 매번 프록시 내부의 루프백 주소에 새로 연결해 활성 서비스 두 개를 읽는다. 실행 중인 후보가 있어도 실제로 선택된 앱의 상태와 백엔드 로그만 기존 이름으로 집계한다. 대상이 중복되거나 없으면 다른 후보를 대신 집계하지 않는다. 경로 조회 자체가 실패하면 수집 실패로 보고한다.

최초 이전 전 수집기 교체가 별도로 필요하다. 배포 도구 묶음에 이 수집기는 들어 있지 않다. 기존 운영 서버에서는 신규 설치 스크립트를 재실행하지 않는다. 검토한 수집기를 별도 경로에 준비해 전송 없는 직접 검사로 비교하고 별도 운영 승인을 거쳐 교체한다. 프록시를 원래 구성으로 돌린 후에도 이 수집기를 쓸 수 있다.

## 로컬 확인

저장소 루트에서 아래 명령을 실행한다. Python 3.12 이상과 AWS CLI v2를 사용한다. CLI 입력 검사는 실제 API를 호출하지 않으며 CLI 미설치 시 해당 검사가 생략된다. Docker 검사는 로컬에 받아 둔 고정 이미지의 셸로 시험용 로그를 만든다. 별도 프로젝트만 생성·정리한다.

```bash
python3 -B -m unittest discover -s infra/scripts/monitoring
python3 -B infra/scripts/backup/test_backup.py
bash infra/scripts/monitoring/check-docker.sh
cd infra/scripts/monitoring
tar -cf - baton-monitoring.service baton-monitoring.timer | docker run --pull=never --rm \
  --network none -i --entrypoint bash postgres:18.7-trixie -ec \
  'cd /tmp; tar xf -; systemd-analyze verify ./baton-monitoring.service ./baton-monitoring.timer'
```

## 승인 후 설치

1. [Terraform 적용과 권한](../../terraform/monitoring/README.md)을 먼저 확인한다. 원본 develop에 병합된 커밋의 깨끗한 작업 폴더에서 계정·서버·데이터 EBS를 대조한다. 아래 명령은 운영자 SSM Run Command의 입력 JSON만 만든다. 출력에는 서버 정보가 있어 비공개로 전달한다.

```bash
bash infra/scripts/monitoring/package.sh "$BATON_ACCOUNT_ID" "$INSTANCE_ID" "$DATA_VOLUME_ID"
```

2. 해당 EC2 하나에만 승인된 관리자 세션으로 실행한다. 설치 전에 [CLI 실행 검사](check-aws-cli.sh)가 임시 systemd 서비스에서 같은 PATH와 보호 옵션으로 `aws --version`을 실행한다. AWS CLI v2를 시작하지 못하면 설치를 중단한다. 기존 파일을 덮어쓰지 않으며 발송이나 타이머 시작을 하지 않는다. 점검 결과의 FailedChecks, 5개 서비스 상태와 백업·WAL을 확인한다. 다음은 **서버에서 실행하는 명령**이다.

```bash
python3 -B /opt/baton/monitoring/collector.py
systemctl enable --now baton-monitoring.timer
systemctl list-timers baton-monitoring.timer
journalctl -u baton-monitoring.service --since '5 minutes ago'
```

3. CloudWatch의 `Baton/Production`과 `/baton/prod/monitoring`에서 같은 인스턴스에 수집되는지 대조한다. 수집기는 매분 20초에 한 번 실행한다. 실제 문자 등록·발송·검증은 [운영 반영 순서](../../terraform/monitoring/README.md#운영-반영-순서)를 따른다.
4. 수집기 복귀는 문자 동작을 먼저 끄고 `systemctl disable --now baton-monitoring.timer`로 예약을 중단한다. 이미 진행 중인 서비스 종료까지 확인한다. 백업·웹·데이터 서비스는 그대로 둔다. 새로 설치한 파일과 IAM 권한의 제거는 변경 계획을 확인한 뒤 진행한다.

## 직접 점검만 성공하고 자동 전송이 실패할 때

직접 실행한 수집기는 기본적으로 AWS에 전송하지 않는다. 설치 전 CLI 검사도 프로그램 시작만 확인한다. 전송 성공은 CloudWatch의 최신 지표와 요약 로그에서 확인한다.

- Ubuntu에서 Snap으로 AWS CLI를 설치했다면 `/snap/bin/aws` 실행기가 홈 디렉터리 보호나 권한 상승 차단에 걸릴 수 있다. 점검 서비스는 일반 설치 경로를 먼저 보고, Snap 설치본은 `/snap/aws-cli/current/bin/aws`를 사용한다. 패키지 갱신 후 경로가 달라지면 실제 설치 위치를 확인한다. 보호 옵션은 유지한다.
- 기존 서버는 설치 묶음을 다시 실행하지 않는다. 등록된 서비스 파일을 백업하고, [검토한 서비스 파일](baton-monitoring.service)과의 차이가 실행 경로 한 줄인지 확인한다. `systemd-analyze verify`로 검사한 파일을 `/etc/systemd/system/baton-monitoring.service`에 권한 0644로 반영한다.
- `systemctl daemon-reload` 후 `systemctl start baton-monitoring.service`를 실행한다. 예약 실행에서도 매분 로그가 도착하고 `CollectorHealthy`가 1인지 확인한다. 변경 후 실행 실패 시 백업한 서비스 파일을 복원하고 다시 `systemctl daemon-reload`한다. 다른 서비스는 재시작할 필요가 없다.

## 첫 경보 기준과 장애 대응

아래 값은 [시험할 초깃값](../../terraform/monitoring/alarms.tf)이다. 부하 시험 결과에 따라 조정한다. 기본 1분 주기이며 CloudWatch 처리 지연이나 [누락 데이터 판정](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/alarms-and-missing-data.html)으로 실제 통지는 늦어질 수 있다.

| 감시 대상 | 경보 조건 | 첫 확인 |
| --- | --- | --- |
| 수집기 | 실패 또는 지표 누락 3회 | EC2 상태, 타이머, IAM과 외부 통신, EBS 마운트, 요약 로그 |
| EC2 상태·CPU·크레딧 | 상태 검사 2회 실패, 5분 단위 CPU 85% 이상 또는 크레딧 10 미만 3회 | 인스턴스 상태와 신규 부하, T3 추가 요금 |
| 메모리·디스크 | 메모리 90% 이상, 루트 또는 데이터 80% 이상 5회 | 컨테이너 사용량, 이미지·로그·WAL 증가량. DB·WAL 임의 삭제 금지 |
| 컨테이너 | PostgreSQL·Redis 2회, Nginx·프런트·백엔드 3회 연속 비정상 | 배포 이력과 Docker 상태. 재시작 전 세션과 데이터 영향 확인 |
| 웹·API | 홈 200 또는 비로그인 API 401 검증 실패 3회, 해당 API 점검 응답 2초 이상 3회 | Nginx, 앱 상태와 직전 버전 비교 |
| HTTP 5xx | 직전 1분에 5건 이상 2회 | Nginx와 Spring 오류 건수, 배포 시각 대조 |
| 백업·WAL | 백업 검사나 WAL 전송기 이상 2회 | [백업 실패 대응](../backup/README.md#4-실패-대응)과 타이머 상태 확인 |
| HTTPS | 실제 인증서 잔여 기간 14일 미만 또는 검증 실패 2회 | [인증서 갱신](../https/README.md) 및 Nginx 반영 확인 |

- 서버가 통째로 정지하면 수집 중단을 경보로 판정한다. 개별 지표의 결측은 복구로 간주하지 않는다. 7-1의 검사 결과와 매분 타이머 실행 흔적, 백업·덤프 26시간, WAL 전송기 120초 기준을 함께 확인한다.
- 웹 이전 전에는 EC2 내부의 Nginx만 점검한다. HTTPS 활성화 후에는 두 도메인의 인증서와 대표 주소의 HTTPS를 로컬 포트로 검사한다. 처음 활성화된 뒤에는 `/var/lib/baton-monitoring/require-tls`가 남아 HTTP로 조용히 돌아가지 않는다. 정상적인 HTTP 복귀 시에도 의도한 변경인지 확인한다. 외부 인터넷과 DNS 경로는 웹 전환 시 별도로 시험한다.
- Nginx 접근 로그에서 5xx 건수, Spring 표준 출력에서 ERROR 행 수만 센다. 원문과 조회 경로, 쿼리, IP, 쿠키, 개인정보는 전송하지 않는다. 최근 컨테이너 교체나 로그 회전으로 직전 구간 일부가 누락될 수 있다. 로그당 5천 행을 넘으면 수집 실패로 표시한다. API 지연은 내부 점검 요청의 응답 시간이며 전체 사용자 요청의 백분위수는 아니다.
