# 바톤 백엔드

바톤은 학원과 강사가 근무 조건을 먼저 확인하고, 양측이 동의하면 면접을 위해 연락처를 주고받는 서비스입니다.

[배포 전 Docker 통합 검사](infra/docker/README.md)에서는 Nginx, Next.js, Spring Boot, PostgreSQL, Redis를 한 번에 실행합니다. 평소 IDE에서 개발할 때는 아래 방법으로 데이터 서비스만 실행합니다.

## 로컬에서 실행하기

JDK 21과 Docker Compose가 필요합니다. VS Code와 IntelliJ에서 같은 백엔드 폴더를 열고, 모든 명령은 `gradlew`가 있는 루트에서 실행합니다.

### 최초 설정

[환경변수 예시](.env.example)를 참고해 루트에 `.env`를 만듭니다. macOS에서는 다음 명령으로 비밀번호 세 개를 무작위로 채울 수 있습니다. 기존 파일은 덮어쓰지 않습니다.

```sh
(
  set -eC
  umask 077
  sed -e "s/^BATON_POSTGRES_ADMIN_PASSWORD=$/BATON_POSTGRES_ADMIN_PASSWORD=$(openssl rand -hex 32)/" \
      -e "s/^BATON_DB_PASSWORD=$/BATON_DB_PASSWORD=$(openssl rand -hex 32)/" \
      -e "s/^BATON_REDIS_PASSWORD=$/BATON_REDIS_PASSWORD=$(openssl rand -hex 32)/" \
      .env.example > .env
)
```

[로컬 Compose](infra/docker/compose.local.yml)는 PostgreSQL과 Redis를 `127.0.0.1`에만 연결합니다. 기본 포트 5432와 6379를 다른 프로그램이 사용하면 `.env`에서 조정합니다. PostgreSQL은 새 볼륨을 처음 만들 때 [앱 계정](infra/docker/init-local.sql)의 비밀번호를 설정합니다. 같은 볼륨을 계속 쓸 때는 기존 `.env`를 유지합니다.

### 개발 시작

```sh
docker compose --env-file .env -f infra/docker/compose.local.yml up -d --wait
./gradlew bootRun --args='--spring.profiles.active=local'
```

IDE의 실행 버튼을 사용할 때는 두 번째 명령을 생략합니다. 두 IDE 모두 `BatonBackApplication`을 실행하고 작업 디렉터리를 백엔드 루트로 지정합니다. [local 프로필](src/main/resources/application-local.yaml)이 직접 `.env`를 읽습니다.

| IDE | 실행 설정 |
| --- | --- |
| VS Code | Java 실행 구성의 `args`에 `--spring.profiles.active=local`을 넣습니다. |
| IntelliJ IDEA | 실행 구성의 Program arguments에 `--spring.profiles.active=local`을 넣습니다. |

서버는 한 곳에서만 실행합니다. 로컬 주소는 `http://127.0.0.1:8080`입니다. Flyway가 시작 시 `src/main/resources/db/migration/` 아래의 스크립트를 적용하고 JPA는 스키마를 검증합니다.

### 종료와 테스트

서버를 먼저 종료한 뒤 아래 명령으로 두 컨테이너를 내립니다. PostgreSQL 데이터는 볼륨에 유지되고 Redis 임시 값은 사라집니다. `down -v`는 DB 볼륨도 삭제하므로 주의합니다.

```sh
docker compose --env-file .env -f infra/docker/compose.local.yml down
```

`./gradlew build`는 Testcontainers로 별도의 PostgreSQL과 Redis를 실행합니다. Docker만 실행 중이면 로컬 Compose와 `.env` 없이도 테스트할 수 있습니다.
