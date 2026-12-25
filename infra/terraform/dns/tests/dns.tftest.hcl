# 실계정과 통신하지 않는다. 아래 DKIM 식별자는 테스트 전용이다.
mock_provider "aws" {
  override_during = plan
  mock_data "aws_eip" {
    defaults = {
      public_ip            = "192.0.2.42"
      network_interface_id = "eni-0123456789abcdef0"
    }
  }
  mock_resource "aws_route53_zone" {
    defaults = {
      zone_id      = "Z0123456789"
      arn          = "arn:aws:route53:::hostedzone/Z0123456789"
      name_servers = ["ns-1.example.org", "ns-2.example.org", "ns-3.example.org", "ns-4.example.org"]
    }
  }
}

variables {
  aws_account_id = "123456789012"
  records = merge({
    "@/A"       = { ttl = 600, values = ["216.198.79.1"] }
    "www/CNAME" = { ttl = 600, values = ["d53052733dbaed79.vercel-dns-017.com."] }
    "@/TXT"     = { ttl = 300, values = ["example", "example-2"] }
    }, { for ch in ["a", "b", "c"] : "${join("", [for i in range(32) : ch])}._domainkey/CNAME" => {
      ttl = 600, values = ["${join("", [for i in range(32) : ch])}.dkim.amazonses.com."]
    } }
  )
}

run "mirror" {
  command = plan
  assert {
    condition = (
      !aws_route53_zone.site.force_destroy && length(aws_route53_record.service) == 6 &&
      aws_route53_record.service["@/A"].name == "baton26.kr" &&
      aws_route53_record.service["www/CNAME"].name == "www.baton26.kr" &&
      length(aws_route53_record.service["@/TXT"].records) == 2 &&
      alltrue([for key, record in aws_route53_record.service :
        record.zone_id == "Z0123456789" && !record.allow_overwrite && record.ttl == var.records[key].ttl
      ])
    )
    error_message = "기존 레코드와 TTL을 새 영역에만 복제해야 합니다."
  }
  assert {
    condition = (
      aws_iam_role_policy.acme.role == "baton-prod-ec2" &&
      length(jsondecode(aws_iam_role_policy.acme.policy).Statement) == 3 &&
      jsondecode(aws_iam_role_policy.acme.policy).Statement[0].Action == "route53:ListHostedZones" &&
      jsondecode(aws_iam_role_policy.acme.policy).Statement[1].Action == "route53:GetChange" &&
      jsondecode(aws_iam_role_policy.acme.policy).Statement[2].Resource == "arn:aws:route53:::hostedzone/Z0123456789" &&
      jsondecode(aws_iam_role_policy.acme.policy).Statement[2].Condition["ForAllValues:StringEquals"] == {
        "route53:ChangeResourceRecordSetsNormalizedRecordNames" = ["_acme-challenge.baton26.kr", "_acme-challenge.www.baton26.kr"]
        "route53:ChangeResourceRecordSetsRecordTypes"           = ["TXT"]
        "route53:ChangeResourceRecordSetsActions"               = ["UPSERT", "DELETE"]
      }
    )
    error_message = "인증서 검증 TXT 이외의 변경을 허용할 수 없습니다."
  }
}

run "reject_early_cutover" {
  command = plan
  variables {
    records = merge(var.records, { "@/A" = { ttl = 60, values = ["192.0.2.1"] } })
  }
  expect_failures = [aws_route53_zone.site]
}

run "ec2_web_only" {
  command = plan
  variables { web_on_ec2 = true }
  assert {
    condition = (
      one(aws_route53_record.service["@/A"].records) == "192.0.2.42" &&
      one(aws_route53_record.service["www/CNAME"].records) == "baton26.kr." &&
      alltrue([for key, record in aws_route53_record.service :
        record.type == split("/", key)[1] && record.ttl == var.records[key].ttl &&
        (contains(["@/A", "www/CNAME"], key) || record.records == var.records[key].values)
      ])
    )
    error_message = "웹 대상만 바꾸고 TXT와 DKIM을 보존해야 합니다."
  }
}

run "vercel_return" {
  command = plan
  assert {
    condition     = length(data.aws_eip.web) == 0 && alltrue([for key, record in aws_route53_record.service : record.records == var.records[key].values])
    error_message = "기본값은 EIP 조회 없이 모든 기존 주소를 유지해야 합니다."
  }
}

run "reject_missing_dkim" {
  command = plan
  variables {
    records = { for key, val in var.records : key => val if !startswith(key, "aaaa") }
  }
  expect_failures = [aws_route53_zone.site]
}

run "reject_nameserver_override" {
  command = plan
  variables {
    records = merge(var.records, { "@/NS" = { ttl = 60, values = ["ns.example.org."] } })
  }
  expect_failures = [var.records]
}
