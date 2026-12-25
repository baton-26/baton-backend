locals {
  domain = "baton26.kr"
  # 원본 입력은 복귀용으로 보존한다. 이름·유형·TTL을 유지해 두 레코드만 제자리에서 바꾼다.
  vercel = {
    "@/A"       = "216.198.79.1"
    "www/CNAME" = "d53052733dbaed79.vercel-dns-017.com."
  }
}

variable "web_on_ec2" {
  type        = bool
  nullable    = false
  default     = false
  description = "공개 경로 검증 후에만 웹을 전환한다. false면 기존 Vercel 값으로 복귀한다."
}

# 수기로 입력한 IP나 임시 시험 서버로 전환하지 않는다. 운영 EIP가 유일해야 한다.
data "aws_eip" "web" {
  count = var.web_on_ec2 ? 1 : 0
  tags  = { Name = "baton-prod-server" }

  lifecycle {
    postcondition {
      condition     = can(regex("^eni-[a-f0-9]+$", self.network_interface_id)) && can(cidrnetmask("${self.public_ip}/32"))
      error_message = "연결된 운영 Elastic IP가 필요합니다."
    }
  }
}

locals {
  # www는 기존 CNAME을 유지한다. A로 유형을 교체하면 삭제 보호와 충돌한다.
  web_values = var.web_on_ec2 ? {
    "@/A"       = toset([data.aws_eip.web[0].public_ip])
    "www/CNAME" = toset(["${local.domain}."])
  } : {}
}

variable "records" {
  description = "가비아 전체 목록과 대조한 서비스 레코드. 같은 이름과 유형은 한 집합으로 관리한다."
  type = map(object({
    ttl    = number
    values = set(string)
  }))
  nullable = false

  # 이 구성에서 직접 다루지 않는 레코드는 무시하지 않고 위임을 중지한다.
  validation {
    condition = alltrue([for key, r in var.records :
      can(regex("^(@|[a-z0-9_-]+([.][a-z0-9_-]+)*)/(A|AAAA|CNAME|MX|TXT|CAA|SRV)$", key)) &&
      !startswith(key, "_acme-challenge") &&
      !strcontains(key, "baton26.kr/") &&
      r.ttl >= 1 && r.ttl == floor(r.ttl) && length(r.values) > 0 &&
      alltrue([for v in r.values : length(trimspace(v)) > 0]) &&
      (!endswith(key, "/CNAME") || length(r.values) == 1)
    ])
    error_message = "소문자 상대 이름/유형, TTL과 값을 확인하세요. NS·SOA와 인증서용 TXT는 별도 관리합니다."
  }
}

# 발급된 네임서버를 기존 DNS에 복사하지 않는다. 등록기관의 NS는 운영자가 별도로 바꾼다.
resource "aws_route53_zone" "site" {
  name          = local.domain
  comment       = "Baton public DNS"
  force_destroy = false

  lifecycle {
    prevent_destroy = true
    precondition {
      condition = (
        alltrue([for key, target in local.vercel : try(one(var.records[key].values) == target, false)]) &&
        alltrue([for key in keys(var.records) :
          !contains(["@/AAAA", "@/CNAME", "www/A", "www/AAAA"], key) &&
          (!startswith(key, "www/") || key == "www/CNAME")
        ])
      )
      error_message = "기존 Vercel 기본 주소 및 www를 보존하고 충돌하는 레코드를 확인하세요."
    }
    precondition {
      condition = length([for key, record in var.records : key
        if can(regex("^[a-z0-9]{32}[.]_domainkey/CNAME$", key)) &&
        try(one(record.values) == "${split(".", key)[0]}.dkim.amazonses.com.", false)
      ]) == 3
      error_message = "SES에서 발급한 Easy DKIM 레코드 3건과 각 CNAME 대상을 확인하세요."
    }
  }
}

resource "aws_route53_record" "service" {
  for_each = var.records
  zone_id  = aws_route53_zone.site.zone_id
  name     = split("/", each.key)[0] == "@" ? local.domain : "${split("/", each.key)[0]}.${local.domain}"
  type     = split("/", each.key)[1]
  ttl      = each.value.ttl
  records  = lookup(local.web_values, each.key, each.value.values)

  allow_overwrite = false
  lifecycle {
    prevent_destroy = true
  }
}

# 인증서 도구는 인스턴스 역할을 사용한다. DNS 서비스 레코드를 수정하는 권한은 주지 않는다.
resource "aws_iam_role_policy" "acme" {
  role = "baton-prod-ec2"
  name = "baton-prod-acme-dns"
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = "route53:ListHostedZones"
        Resource = "*"
      },
      {
        Effect   = "Allow"
        Action   = "route53:GetChange"
        Resource = "arn:aws:route53:::change/*"
      },
      {
        Effect   = "Allow"
        Action   = "route53:ChangeResourceRecordSets"
        Resource = aws_route53_zone.site.arn
        Condition = {
          "ForAllValues:StringEquals" = {
            "route53:ChangeResourceRecordSetsNormalizedRecordNames" = [
              "_acme-challenge.baton26.kr", "_acme-challenge.www.baton26.kr"
            ]
            "route53:ChangeResourceRecordSetsRecordTypes" = ["TXT"]
            "route53:ChangeResourceRecordSetsActions"     = ["UPSERT", "DELETE"]
          }
          Null = {
            "route53:ChangeResourceRecordSetsNormalizedRecordNames" = "false"
            "route53:ChangeResourceRecordSetsRecordTypes"           = "false"
            "route53:ChangeResourceRecordSetsActions"               = "false"
          }
        }
      }
    ]
  })
}

output "name_servers" {
  value       = sort(aws_route53_zone.site.name_servers)
  description = "기존 DNS와 직접 비교한 뒤 가비아에 위임할 대상"
}

output "zone_id" {
  value = aws_route53_zone.site.zone_id
}
