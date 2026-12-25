# EC2 내부에서 HTTPS 검증하기

## 웹 공개와 복귀

8-2에서는 모의 계획과 격리 시험까지만 수행한다. 아래 절차는 **운영 전환이 승인된 뒤** 적용한다. 기본값은 내부 HTTPS와 기존 Vercel 주소다. 서버 도구의 버전, 운영 이미지 두 개의 SHA, 기존 웹 레코드와 TTL, 인증서 수명, 현재 백업 상태를 먼저 기록한다.

1. 서버 묶음을 준비하고 `/opt/baton/state/`에 기존 `google-site-verification`과 같은 방법으로 `naver-site-verification`을 둔다. 각 파일에는 해당 서비스의 공개 태그 값 한 줄만 넣는다. 원본 웹과 일치하는지 확인한다. 네이버 파일이 없는 기존 서버는 내부 HTTPS를 유지할 수 있다.
2. 보안 그룹 수신이 닫힌 상태에서 가입 표시 파일이 없고 두 앱이 가입 차단 상태인지 확인한다. 운영자 전용 `bash /opt/baton/current/scripts/https/site.sh public`은 프론트와 프록시를 다시 만들고 구글·네이버, 로그인 전 API와 인증서를 내부에서 검사한다. 기존 관리자 포트를 보존하고 HTTP 80과 HTTPS 443만 추가한다. 실패하면 내부 HTTPS 복귀와 수신 차단을 확인한다.
3. 운영 Terraform 입력에 기존 값을 모두 유지하며 `prod`의 `enable_public_web=true`를 저장한다. 보안 그룹 한 곳만 수정하는 계획을 확인한다. 적용 후 DNS 변경 전에 별도 네트워크에서 두 이름에 대해 `curl --resolve`로 운영 EIP를 지정한다. TLS·308 이동 방향·홈·사이트맵·검색 태그·미로그인 401·CSRF와 가입 차단을 검사한다.
4. 별도 [DNS 구성](../../terraform/dns/main.tf)에서 원래 `records`를 보존하고 `web_on_ec2=true`를 저장한다. 운영 EIP와 실제 인터페이스를 대조한다. 루트 A는 고정 IP, www CNAME은 `baton26.kr.`로 바뀐다. 호스팅 영역·레코드 교체, DKIM·메일·인증서 관련 변경이 있으면 멈춘다. 두 값만 수정하는 계획을 승인받아 반영한 뒤 두 주소의 외부 응답과 오류율을 관찰한다.
5. 이상이 있으면 `web_on_ec2=false`로 두 웹 값부터 복구한다. DNS 캐시가 남아 있는 동안 두 경로를 관찰한다. 기존 Vercel이 회원 API를 제공하지 못하므로 실회원 쓰기가 시작된 뒤에는 이 절차만으로 복구되지 않는다. 이미지 복귀와 회원 API 제공 여부를 별도로 판단한다. 안전하게 AWS 수신을 닫을 수 있으면 `enable_public_web=false`를 적용하고 `site.sh private`으로 두 공개 포트를 해제한다. `site.sh off`는 내부 TLS까지 끄므로 웹 복귀에는 사용하지 않는다.

## 내부 HTTPS 준비

[1차 DNS 위임](../../terraform/dns/README.md)이 안정된 후 진행한다. 웹은 계속 Vercel에서 서비스한다. [추가 Compose 설정](compose.yml)은 기존 배포 점검용 18080, 리다이렉트 점검용 18081, TLS 점검용 18443을 모두 호스트의 127.0.0.1에만 연결한다. 외부 80·443과 가입·발송 설정은 그대로 둔다.

## 로컬 리허설

저장소 루트에서 실행한다. 두 앱의 최신 호환 이미지와 Docker Compose v2, Bash, OpenSSL 3, Python 3, curl, jq가 필요하다.

```bash
bash infra/scripts/tests/check-https.sh baton-back:stage3 baton-front:stage3
```

[시험](../tests/check-https.sh)은 새 DB와 두 계정, 임시 CA를 쓴다. 두 도메인으로 요청하되 curl 연결은 로컬로 제한한다. 메일의 일회용 값은 격리된 DB에서만 시험용으로 대체한다. 인증서 교체와 실패 복귀, 가입·인증·로그인·세션 분리·재설정, 프록시 로그와 컨테이너 유지를 확인한다. 실제 메일 수신과 브라우저 화면은 별도 검사한다.

## 서버 사전 확인

1. 운영자 SSM에서 EC2와 데이터 EBS, 현재 앱별 정상 SHA와 이전 SHA를 대조한다. [설치 절차](../README.md)에 따라 승인된 서버 묶음을 설치한다. 현재 서버의 가입 설정과 검사 절차를 포함하는 커밋을 사용한다. 이전 서버 묶음과 바인드 마운트 원본을 보존한다.
2. Vercel 운영 홈의 `google-site-verification` 메타 태그가 한 개인지 확인한다. 기존 태그의 공개 content 값만 root 소유 0600 파일 `/opt/baton/state/google-site-verification`에 한 줄로 둔다. 로그인 코드나 Google 계정 비밀번호를 쓰지 않는다. 프론트엔드가 런타임의 `GOOGLE_SITE_VERIFICATION`을 지원해야 한다.
3. Route 53 위임, CAA 제한, 두 도메인의 기존 `_acme-challenge` 레코드 유무와 EC2 역할을 확인한다. 기존 레코드가 있으면 덮어쓰지 않는다. 호스트에서 `apt-get update` 후 `apt-get install --no-install-recommends certbot python3-certbot-dns-route53`을 실행하고 `certbot plugins`에서 [dns-route53](https://certbot-dns-route53.readthedocs.io/en/stable/)을 확인한다. 장기 AWS 키는 두지 않는다.
4. [Let's Encrypt 약관](https://letsencrypt.org/repository/)과 운영 메일 주소 사용을 승인받은 후에만 발급한다. 시험 발급도 외부 ACME 요청과 실제 DNS TXT 변경을 포함한다. 운영 인증서의 도메인 이름은 공개된다.

## 발급과 확인

EC2의 root Bash에서 각 단계 성공을 확인한다. `BATON_ACME_EMAIL`은 승인된 담당자 메일 주소로 지정한다. 인증서 작업과 앱 교체는 같은 배포 잠금을 쓴다.

```bash
set -euo pipefail
cd /opt/baton/current/scripts/https
export BATON_ACME_EMAIL="${BATON_ACME_EMAIL:?}"
bash certificate.sh stage
bash certificate.sh issue
bash certificate.sh test
bash site.sh on
bash probe.sh
bash certificate.sh schedule
systemctl start baton-certificate.service
systemctl list-timers baton-certificate.timer
```

- [발급 도구](certificate.sh)는 `/data/baton-tls/acme` 아래의 계정 키와 발급 이력을 호스트에 둔다. [Nginx가 읽는 PEM](https://nginx.org/en/docs/http/ngx_http_ssl_module.html#ssl_certificate)은 체인과 개인 키를 함께 담는다. `nginx/site.pem`을 root와 그룹 101만 읽을 수 있게 설정하고 상위 디렉토리를 읽기 전용으로 마운트한다. 인증서 파일을 로그에 출력하지 않는다.
- [전환](site.sh)은 프론트엔드와 Nginx만 다시 만든다. 전환 후에는 앱 CD 및 복귀에도 [HTTPS 검사](probe.sh)가 추가된다. 실제 앱의 비로그인 401, CSRF 쿠키, 대표 주소와 검색 인증 태그가 맞아야 한다. 공개 전에는 브라우저에서 두 역할과 메일 링크를 시험한다. 실제 가입 허용과 웹 이전은 별도 승인 대상이다.
- [프록시](nginx.conf)는 Docker DNS로 변경된 앱 주소를 찾는다. 인증 POST에 연결 IP당 분당 30건, 순간 초과 15건을 시험값으로 사용한다. 공용망·학교 환경, 프록시 추가 여부를 고려해 공개 전에 조정한다. 경로·쿼리·쿠키는 로그에 남기지 않는다. 원문이 담길 수 있는 HTTP 오류 로그를 제외하므로 상태 코드와 직접 응답 검사를 함께 확인한다.
- 전용 systemd 타이머가 하루 두 번 갱신 여부를 확인한다. 기본 타이머의 설정 경로와 다르다. Certbot이 정한 시점에 갱신하고 새 파일을 같은 디스크에서 원자적으로 교체한다. `nginx -t`와 reload 후 실제 제공하는 인증서를 대조한다. 운영 전에는 타이머 실패와 만료 감시를 별도 알림으로 연결한다.

## 실패 시 복귀

- 갱신 반영에 실패하면 직전 PEM을 복구하고 실패 상태를 반환한다. `systemctl status baton-certificate.service`와 인증서 만료·서빙 상태를 다시 점검한다. 갱신 자체가 실패하면 기존 파일을 유지한다.
- 전환 검사 실패 시 이전 모드 복귀를 시도한다. 수동 복귀는 `bash /opt/baton/current/scripts/https/site.sh off`로 실행한다. 18080 웹과 API, 배포 상태, 기존 데이터 컨테이너를 확인한다. 복귀해도 갱신 타이머는 계속 동작한다. 이전 묶음으로 되돌리거나 DNS 위임을 철회하기 전에는 `systemctl disable --now baton-certificate.timer`를 실행하고 진행 중인 갱신이 끝났는지 확인한다.
- 활성 모드에서 Compose나 Nginx 설정이 바뀌면 설치를 거부한다. 이 사전 검증 단계에서만 모드를 잠시 해제하고 재설치한 뒤 다시 검사한다. 실제 웹 전환 후에는 서비스 영향을 검토해 별도 복귀 절차를 사용한다.
