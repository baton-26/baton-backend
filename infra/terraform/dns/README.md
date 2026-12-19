# DNS만 Route 53으로 위임하기

등록기관은 가비아에 두고 웹은 Vercel에 유지한다. 이 구성은 등록기관, EC2 포트, 메일 발송 설정을 변경하지 않는다. [공개 영역과 조회 요금](https://aws.amazon.com/route53/pricing/)은 영역을 만든 뒤부터 발생한다.

## 기존 영역 보존

1. 가비아 관리 화면에서 전체 레코드의 이름·유형·TTL·값, 네임서버와 DNSSEC 설정을 별도로 보존한다. 공개 DNS 질의만으로 하위 도메인을 모두 찾을 수 없다. 변경 작업 중에는 양쪽 영역에 같은 값을 유지한다.
2. 상위 서버에서 `dig @g.dns.kr +norecurse baton26.kr NS`와 `dig @g.dns.kr +norecurse baton26.kr DS`를 확인한다. DS가 있거나 DNSSEC 상태가 불분명하면 중단하고 [서명된 영역의 이전 절차](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/migrate-dns-domain-in-use.html)를 먼저 검토한다. 가능하면 NS TTL을 먼저 낮추고 이전 TTL이 지난 후 위임한다. 상위 서버의 TTL도 별도로 고려한다.
3. 이 디렉토리에 Git에서 제외한 `terraform.tfvars.json`을 소유자만 읽게 만든다. 아래 예시에 **실제** SES Easy DKIM CNAME 3개와 가비아에서 확인한 나머지 레코드를 추가한다. 같은 이름·유형은 한 집합에 넣는다. MX의 우선순위와 TXT의 대소문자를 보존한다. 기존 NS·SOA는 새 영역에서 자동 생성되므로 제외한다.

```json
{
  "aws_account_id": "<바톤 계정 번호>",
  "records": {
    "@/A": {"ttl": 600, "values": ["216.198.79.1"]},
    "www/CNAME": {"ttl": 600, "values": ["d53052733dbaed79.vercel-dns-017.com."]},
    "<selector>._domainkey/CNAME": {"ttl": 600, "values": ["<selector>.dkim.amazonses.com."]}
  }
}
```

[Terraform](main.tf)은 현재 웹 대상 변경과 인증서 도구 전용 이름을 거부한다. 위임된 하위 영역, 와일드카드, 긴 TXT 등 그대로 표현하거나 비교할 수 없는 값이 있다면 누락한 채로 진행하지 않는다. [비교 도구](check-dns.py)는 Python 3와 dig를 사용하며 입력한 항목만 확인한다.

## 계획과 위임을 분리하기

기존 [상태 버킷 설정](../README.md)을 사용한다. `production.tfbackend`에는 버킷 이름과 허용 계정만 지정한다. DNS 전용 키는 `prod/dns.tfstate`다. 운영자 임시 인증 주체, 기본 작업 공간, 기존 호스팅 영역·동일 이름 역할 정책 유무를 확인한다. 같은 영역이 이미 있으면 새로 만들지 않는다.

```bash
set -euo pipefail
umask 077
python3 check-dns.py terraform.tfvars.json
terraform init -backend-config=../production.tfbackend -lockfile=readonly
terraform plan -out=review.tfplan
terraform show review.tfplan
```

- 최초 계획은 퍼블릭 영역 1개, 확인한 서비스 레코드 집합 수만큼, 서버 역할에 인라인 정책 1개를 추가한다. 기존 영역 덮어쓰기·삭제·교체를 허용하지 않는다. 서버는 영역 목록과 변경 상태를 조회하고 이 영역의 두 인증서용 TXT에만 UPSERT 및 DELETE할 수 있다. [권한 조건](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/specifying-conditions-route53.html)을 확인한다.
- 실제 적용 승인 후에만 `terraform apply review.tfplan`을 실행한다. 영역 ID와 4개 NS를 기록한다. 동기화 후 아래 명령으로 위임 전에 7곳의 권한 응답을 대조한다. Route 53 콘솔의 전체 목록도 원본과 비교하고 다시 계획했을 때 변경이 없는지 확인한다.

```bash
read -r -a servers <<< "$(terraform output -json name_servers | jq -er 'select(length == 4) | join(" ")')"
[[ ${#servers[@]} == 4 ]] || exit 1
python3 check-dns.py terraform.tfvars.json "${servers[@]}"
terraform plan -detailed-exitcode
```

- **별도 위임 승인 후** 가비아에서 네임서버를 출력된 네 곳으로 한 번에 교체한다. 기존 영역 보존 가능 여부를 먼저 확인한다. 상위 위임과 여러 재귀 DNS의 NS·웹·메일 응답, 기본 주소 308 → www 200, Google 인증 태그·사이트맵과 SES DKIM 성공을 반복 확인한다. 2026-12-20 확인한 상위 NS TTL은 86,400초다. 이전 캐시가 남아 있는 동안에는 [DNS-01 발급](../../scripts/https/README.md)을 시작하지 않는다.
- **복귀** 시 누락 레코드가 있으면 원본과 대조해 복구한다. 위임 오류가 지속되면 변경 전 NS·DNSSEC 구성을 복원한다. 가비아의 기존 NS는 `ns.gabia.co.kr`, `ns1.gabia.co.kr`, `ns.gabia.net`이었다. 실제 작업 직전 백업으로 재확인한다. 전파 중에는 두 영역을 유지한다. EC2로 웹을 옮기는 절차는 별도다.
