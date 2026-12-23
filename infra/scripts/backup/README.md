# PostgreSQL 백업과 격리 복원

PostgreSQL 18의 내장 도구와 호스트의 AWS CLI v2를 사용한다. [백업 전용 S3와 권한](../../terraform/backup/README.md)과 서버 설치를 분리한다. 앱 배포나 Git 병합으로 운영 DB에 설정이 반영되지 않는다.

## 1. 개발 환경에서 검증

저장소 루트에서 Python 3.12 이상, Docker, AWS CLI v2(`s3api put-object --if-none-match` 지원)가 필요하다. 훈련은 [데이터 Compose](../../docker/compose.data.yml)와 같은 PostgreSQL 이미지, 임시 MinIO를 쓴다. 두 이미지를 미리 받아 둔다. AWS 계정이나 기존 DB 연결 정보는 필요 없다.

```bash
cd infra/scripts/backup
python3 -B test_backup.py
docker pull "$(python3 -B -c 'from postgres import IMAGE; print(IMAGE)')"
docker pull "$(python3 -B -c 'from drill import MINIO; print(MINIO)')"
python3 -B drill.py
docker run --pull=never --network none --rm -i --entrypoint bash \
  "$(python3 -B -c 'from postgres import IMAGE; print(IMAGE)')" -s -- /tmp < write-units.sh
```

[훈련](drill.py)은 호스트 경로가 없는 임시 DB와 루프백 임의 포트의 저장소만 사용한다. 원본 DB를 없앤 뒤 새 컨테이너에서 검사한다. 덤프는 1번 행만, 기본 백업 후 2번을 넣고 삭제하기 직전까지의 시점 복구는 1·2번만 있어야 한다. 삭제 후 추가한 3번은 보이면 안 된다. 잘못된 체크섬·전송 중단·WAL 충돌·누락도 검사한다. 마지막 명령은 임시 Linux 환경에서 systemd 설정을 검사한다.

- 복원 시간은 임시 컨테이너 생성부터 SQL 대조까지다. `incident-to-last-replay`는 가상 장애 시각과 복원본의 마지막 재생 트랜잭션 시각 차이다. 훈련에서는 마지막 WAL을 강제로 전송한다. 운영 장애 시의 손실과 서비스 재개 시간은 별도로 측정한다.
- 운영 기준을 정할 때는 갑작스러운 서버 유실을 가정해 **그 시각에 S3에 도착해 있던 자료만** 사용한다. 실제 규모에서 트랜잭션 누락 구간, 새 호스트 준비와 데이터 검증을 포함한 시간, 디스크 여유를 기록한다. 출시 전과 백업 구성 변경 후에 반복한다.

## 2. 백업 동작과 시험할 값

백엔드 배포 PR과 CD는 [GitHub Actions 백업 검사](release-check.md)에서 아래 작업의 상태를 확인한다. 백업 생성과 복원 훈련은 서버의 기존 절차를 따른다.

| 작업 | 초기 일정 | 성공 조건 |
| --- | --- | --- |
| `base` | 매일 한국 03:00 | `pg_basebackup`으로 기본 백업과 일관성에 필요한 WAL을 압축하고 모든 조각과 완료 목록을 저장 |
| `dump` | 매일 한국 03:30 | `pg_dump -Fc`로 baton DB의 스키마와 데이터를 저장. 소유자·권한·전역 역할 재생성은 별도 |
| `wal` | 상시, `archive_timeout=120s` | 전송 확인 뒤에만 PostgreSQL이 해당 WAL을 보관 완료로 처리 |
| `health` | 매분 | DB 설정, 전송 지연, 실패 기록, 마지막 성공 시각, 디스크 여유 확인 |

- 서버에서만 S3에 접근한다. [보관 명령](notify.sh)은 파일 이름과 해시를 데이터 디렉터리 밖에 남긴다. [전송기](postgres.py)는 원본과 S3 체크섬을 대조한다. 같은 키가 이미 있으면 동일한 내용인지 확인한다. 확인 파일이 180초 안에 오지 않으면 PostgreSQL이 다시 시도한다. [PostgreSQL 연속 보관](https://www.postgresql.org/docs/18/continuous-archiving.html)의 실패 시 WAL 디스크 증가에 주의한다.
- [저장 형식](storage.py)은 `postgres/v1/{base,dump}/클러스터번호/UTC시각-난수/` 아래 128MiB 단위 조각과 마지막 `manifest.json`, `postgres/v1/wal/클러스터번호/파일명.gz`다. 미완료 조각은 수명 주기로 만료된다. Redis, 인증서, 앱 설정은 DB 백업에 포함하지 않는다.
- 단일 주 서버, 기본 테이블스페이스, 16MiB WAL, 같은 타임라인과 고정한 PostgreSQL 18 이미지에서 검증한다. [pg_basebackup](https://www.postgresql.org/docs/18/app-pgbasebackup.html)의 `-Xfetch`는 작업 중 필요한 WAL이 재활용되면 실패한다. 고부하에서 소요 시간과 쓰기량을 측정하고 `wal_keep_size`와 EBS 크기를 조정한다. 120초는 로그 전환 설정이며 업로드 완료 시간을 보장하지 않는다.

## 3. 운영 설치와 활성화는 분리한다

1. **별도 승인 후** S3, 권한과 보관 기간을 적용하고 확인한다. EC2의 `/data` 마운트와 여유 공간, Docker의 `baton-data` 프로젝트, Python 3, AWS CLI v2와 역할을 대조한다. 기존 보관 명령·복제·슬롯·다른 백업 도구가 있으면 중단한다.
2. 승인한 커밋의 저장소 루트에서 [기존 SSM 전달 방식](../README.md#설치-파일-전달)으로 `bash infra/scripts/backup/package.sh "$BATON_ACCOUNT_ID" "$BATON_INSTANCE_ID" "$BATON_VOLUME_ID"`의 출력을 SSM 명령 파라미터로 사용한다. 이 파일은 JSON만 출력한다. 명령 성공 여부를 확인한다. [최초 설치](install.sh)는 `/opt/baton/backup`과 systemd 파일만 준비한다. 기존 설치를 덮어쓰지 않는다.
3. DBA가 기존 `postgresql.auto.conf`와 세 설정의 원래 값을 비공개로 보관하고, 쓰기를 중단할 점검 시간을 승인받는다. 아래는 **해당 EC2에서 운영자가 수행할 명령**이다. 구성만 변경해도 이후 예기치 않은 재시작에 적용되므로 준비되지 않았으면 실행하지 않는다.

```bash
set -euo pipefail
cd /opt/baton/backup
python3 -B server.py configure
(
  flock -w 120 9
  server=$(python3 -B -c 'from server import production; print(production()[1].container)')
  docker restart --timeout 60 "$server"
  for i in {1..60}; do
    if test "$(docker inspect -f '{{.State.Health.Status}}' "$server")" = healthy; then break; fi
    sleep 2
  done
  test "$(docker inspect -f '{{.State.Health.Status}}' "$server")" = healthy
) 9>/opt/baton/deploy.lock
systemctl enable --now baton-wal.service
systemctl start baton-backup@base.service
systemctl start baton-backup@dump.service
systemctl start baton-backup@health.service
systemctl enable --now baton-backup@{base,dump,health}.timer
systemctl list-timers 'baton-backup@*'
```

4. DB와 앱의 정상 응답, `pg_stat_archiver`의 성공 증가 및 `.ready` 적체 해소를 확인한다. 별도 읽기 역할로 S3 완료 목록과 WAL을 확인하고 아래 복원까지 진행한다. 타이머와 WAL 서비스가 재부팅 뒤에도 동작하는지 확인한다. 서버 설치 성공만으로 운영 검증을 종료하지 않는다.

## 4. 실패 대응

- `systemctl --failed`와 `journalctl -u 'baton-backup@*' -u baton-wal.service`를 확인한다. 전송기 응답이 2분, 보관 대기가 5분, 마지막 기본 백업 또는 덤프가 26시간을 넘거나 최근 실패가 남으면 검사에 실패한다. 여유 공간이 20% 또는 1GiB 미만이어도 실패한다. 상태 파일은 `/opt/baton/state/backup`에 있다. 타이머 자체의 중단과 서버 유실은 외부에서 감시해야 한다. [7-2 감시 수집기](../monitoring/README.md)가 타이머와 전송기 상태를 확인한다. CloudWatch 경보와 운영자 문자는 설치와 수신 검증을 마친 뒤 사용한다.
- 저장소·역할·통신 장애가 계속되면 쓰기를 제한한다. `pg_wal`·`archive_status`를 지우거나 보관 명령을 강제로 성공시키지 않는다. 원인 해소 뒤 전송을 재개하고 의심 구간 이후 새 기본 백업을 만든다. 검증한 시각까지만 복구 가능하다고 보고한다.
- 설치를 되돌려야 하면 승인한 점검 시간에 타이머를 멈추고 진행 중인 작업과 미전송 WAL을 확인한다. 전송기를 유지한 채 `archive_command`, `archive_timeout`, `archive_mode`를 원래 설정으로 복원한다. 기존 값이 없던 항목만 `ALTER SYSTEM RESET`한다. 위 잠금 절차로 DB 재시작·상태 확인 후 WAL 전송기를 중지한다. 기존 S3 자료는 보존하고 보관 중단 구간을 기록한다.

## 5. 복원 연습과 사고 대응

운영 서버와 분리한 승인된 호스트에서만 수행한다. 암호화한 임시 디스크에 압축 해제된 전체 DB와 필요한 WAL을 담을 공간을 확보한다. 복구용 임시 읽기 권한을 사용하고 DB·Redis·앱·메일 서비스로의 통신을 차단한다. 신뢰하는 백업만 사용한다.

1. `s3api list-objects-v2`로 해당 버킷의 `postgres/v1/` 아래에서 완료 목록이 있는 백업을 고른다. 덤프나 기본 백업 경로 끝의 `/manifest.json`을 떼어 사용한다. 기본 백업은 목표 시각 전에 끝나야 한다. 같은 클러스터의 WAL 중 목표 이후 트랜잭션까지 포함된 마지막 파일명 24자리(`.gz` 제외)를 고른다.
2. [복구 도구](restore.py)는 새 컨테이너만 만든다. 기본 백업은 [pg_verifybackup](https://www.postgresql.org/docs/18/app-pgverifybackup.html) 검증 후 종료 지점부터 지정한 WAL까지 순서대로 받아 UTC 목표 시각에서 재생을 멈춘다. 파일이 없거나 목표에 도달하지 못하면 실패다. 두 명령은 각각 독립된 연습이다.

```bash
cd infra/scripts/backup
python3 -B restore.py "$BATON_ACCOUNT_ID" "$DUMP_PREFIX"
python3 -B restore.py "$BATON_ACCOUNT_ID" "$BASE_PREFIX" --target "$TARGET_UTC" --last "$LAST_WAL"
```

3. `TARGET_UTC` 형식은 `2026-12-20T10:20:30.123456Z`다. 다른 터미널에서 출력된 로컬 소켓 명령으로 Flyway 이력, 건수와 시점 전후의 변경을 대조한다. 원문 개인정보는 출력하지 않는다. Enter를 누르면 임시 복원본을 정리한다. 비정상 종료 시 이번 작업의 컨테이너와 익명 볼륨만 확인해 정리하고 임시 권한을 회수한다.
4. **운영 승격은 자동화하지 않는다.** 실제 전환에는 별도 승인과 새 영속 볼륨이 필요하다. [복구 후 개인정보 보호 기준](../../../docs/infrastructure.md#5-데이터-보존과-복구)에 따라 기존 Redis 인증 상태를 비우고, 탈퇴·차단·제재·공개 동의·채용 이의·이미 보낸 알림을 대조하기 전까지 열람과 재전송을 차단한다. 전환 후에는 새 타임라인의 기본 백업과 WAL부터 다시 확인한다.
