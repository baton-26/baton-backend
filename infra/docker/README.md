# 다섯 컨테이너로 배포 전 확인하기

평소에 IDE로 개발할 때는 [로컬 실행 방법](../../README.md)을 따릅니다. 여기서는 Docker Compose와 curl을 사용해 별도 데이터로 통합 환경을 실행합니다. 모든 명령은 백엔드 저장소 루트에서 실행합니다.

## 1. 이미지 만들기

두 저장소를 나란히 두고 각각 Dockerfile이 있는 브랜치를 사용합니다. 프론트엔드 폴더가 다르면 마지막 경로를 바꿉니다. 이미지 빌드는 CI의 테스트를 대신하지 않습니다.

```sh
docker build -t baton-back:stage3 .
docker build -t baton-front:stage3 ../baton-front
```

## 2. 최초 설정

macOS와 Linux에서 다음 명령으로 로컬 통합용 `.env.stack`을 만듭니다. 기존 파일은 덮어쓰지 않습니다. 임시 경로에는 테스트 데이터만 둡니다. 기본 포트가 사용 중이면 `BATON_HTTP_PORT`를 조정합니다. 같은 이름의 셸 환경변수가 파일보다 우선하므로 기존 운영 설정과 섞이지 않도록 확인합니다.

```sh
(
  set -eC
  umask 077
  test ! -e .env.stack
  test_dir=$(mktemp -d /tmp/baton-stack.XXXXXXXX)
  mkdir "$test_dir/postgres"
  {
    echo "BATON_POSTGRES_ADMIN_PASSWORD=$(openssl rand -hex 32)"
    echo "BATON_DB_PASSWORD=$(openssl rand -hex 32)"
    echo "BATON_REDIS_PASSWORD=$(openssl rand -hex 32)"
    echo "BATON_POSTGRES_DATA_DIR=$test_dir/postgres"
    echo "BATON_BACKEND_IMAGE=baton-back:stage3"
    echo "BATON_FRONTEND_IMAGE=baton-front:stage3"
    echo "BATON_HTTP_PORT=18080"
  } > .env.stack
)
```

[초기화 SQL](init-local.sql)은 비어 있는 PostgreSQL 데이터 경로에만 적용됩니다. 같은 데이터를 다시 사용할 때는 비밀번호와 디렉터리를 유지합니다. `.env.stack`은 Git에서 제외됩니다. 비밀값이 표시되지 않도록 Compose 설정은 `config --quiet`로 검사합니다.

## 3. 시작과 확인

로컬 통합 시험은 같은 셸에서 아래처럼 임시 서명 키를 환경변수로 준비합니다. 키를 다시 만들면 이전 토큰은 사용할 수 없습니다. 운영 키는 SSM에서만 공급합니다.

```bash
BATON_JWT_PRIVATE_KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null | openssl pkcs8 -topk8 -nocrypt -outform DER | openssl base64 -A)
export BATON_JWT_PRIVATE_KEY
```

[데이터용 Compose](compose.data.yml)가 내부 네트워크를 만든 뒤 [앱용 Compose](compose.app.yml)가 백엔드를 해당 네트워크에 연결합니다. 개발용 `baton-local`과는 프로젝트, 포트, 데이터를 공유하지 않습니다.

앱용 Compose는 신규 회원가입을 기본으로 닫습니다. 로컬 통합 시험에서 가입을 열려면 `.env.stack`에 `BATON_SIGNUP_ENABLED=true`를 지정하고 두 앱을 다시 생성합니다. 소문자 `true`만 허용합니다. IDE의 Spring `local` 프로필과 Next.js 개발 서버는 기존처럼 기본으로 가입을 허용합니다. 웹과 API를 함께 닫는 시험은 운영 빌드의 [로컬 배포 시험](../scripts/README.md#5-aws-없이-시험하기)을 사용합니다.

```sh
docker compose --env-file .env.stack -f infra/docker/compose.data.yml up -d --wait
docker compose --env-file .env.stack -f infra/docker/compose.app.yml up -d --wait
sh infra/docker/check-stack.sh
```

[확인 스크립트](check-stack.sh)는 각 서비스의 상태와 공개 포트, [Nginx 설정](../nginx/nginx.conf), 웹·API 응답을 검사합니다.

| 확인 대상 | 기대 결과 |
| --- | --- |
| [홈](http://127.0.0.1:18080/)과 정적 파일 | Nginx를 거쳐 Next.js 3000번으로 전달하고 200을 받습니다. |
| `/api/v1/infrastructure-check` | Spring Boot 8080번에 원래 경로가 도착합니다. 로그인하지 않은 요청이므로 공통 오류 형식의 401을 받고, 오류 코드(`AUTH_LOGIN_REQUIRED`)와 원래 경로(`instance`)를 대조합니다. 공통 오류 형식 이전에 만든 이미지는 Spring의 기본 404로 확인합니다. |
| `/actuator/health` | 백엔드 내부에서 DB와 Redis를 포함해 확인합니다. Nginx로 접근하면 404입니다. |
| PostgreSQL 18과 Redis | 호스트 포트는 없습니다. DB 데이터는 지정한 경로에 유지되고, Redis는 다시 시작하면 비워집니다. |

로그인 없이 읽는 업무 API가 구현되면 401 대신 실제 읽기 경로로 검사합니다. 프론트엔드 미리보기 계정은 임시 파일을 사용하므로 컨테이너를 교체하면 세션이 사라집니다.

## 4. 앱 하나만 교체하고 종료하기

이미지를 다시 빌드한 뒤 다음 명령으로 교체합니다. 태그를 변경했다면 `.env.stack`의 해당 이미지도 갱신합니다. 프론트엔드는 마지막 인수를 `frontend`로 바꿉니다.

```sh
docker compose --env-file .env.stack -f infra/docker/compose.app.yml up -d --no-deps --wait backend
sh infra/docker/check-stack.sh
```

Nginx는 Docker DNS의 주소를 5초간 캐시한 뒤 갱신합니다. 앱을 교체하는 동안 해당 경로에서 잠시 502가 발생할 수 있습니다. 전체를 종료할 때는 네트워크를 공유하는 앱부터 내립니다.

```sh
docker compose --env-file .env.stack -f infra/docker/compose.app.yml down
docker compose --env-file .env.stack -f infra/docker/compose.data.yml down
```

## EC2 적용 전 확인

- 예시 태그는 ECR의 커밋별 이미지로 교체합니다. 서버에서 소스를 빌드하지 않습니다. 비밀값은 Parameter Store에서 주입합니다.
- PostgreSQL의 `BATON_POSTGRES_DATA_DIR`은 `/data/postgres`입니다. 없는 디렉터리는 자동 생성하지 않습니다. 이 설정만으로는 EBS 마운트 여부를 알 수 없으므로 서버 부팅 시 지정한 볼륨이 `/data`에 마운트됐는지 확인한 뒤에만 DB를 시작해야 합니다.
- 현재 HTTP는 로컬 주소로만 열립니다. 실제 외부 공개 전에 도메인과 TLS를 구성하고, 프록시가 전달하는 출처와 인증 쿠키를 다시 검증합니다.
- 연결 대기 시간과 상태 검사 주기, 로그 한도는 로컬 시험값입니다. 요청 로그에는 메서드, 상태 코드, 응답 시간만 기록합니다. 요청 원문을 포함할 수 있는 Nginx 서버 오류 로그는 끄고 기동 오류는 표준 오류에 남깁니다.
