# 실계정과 통신하지 않고 두 서버의 경계와 자동 정리 설정을 검증한다.
mock_provider "aws" {
  override_during = plan
  mock_data "aws_ami" {
    defaults = { id = "ami-0123456789abcdef0" }
  }
  mock_resource "aws_security_group" {
    defaults = { id = "sg-0123456789abcdef0" }
  }
  mock_resource "aws_subnet" {
    defaults = { id = "subnet-0123456789abcdef0" }
  }
}

variables {
  aws_account_id       = "123456789012"
  ubuntu_ami_id        = "ami-0123456789abcdef0"
  run_id               = "ac133abc"
  runtime_boundary_arn = "arn:aws:iam::123456789012:policy/BatonLoadRuntimeBoundary"
}

run "guardrails" {
  command = plan
  assert {
    condition = (
      length(aws_instance.host) == 2 &&
      aws_instance.host["target"].instance_type == "t3.medium" &&
      aws_instance.host["runner"].instance_type == "t3.small" &&
      aws_instance.host["target"].root_block_device[0].volume_size == 20 &&
      aws_instance.host["runner"].root_block_device[0].volume_size == 10 &&
      length(aws_instance.host["runner"].ebs_block_device) == 0 &&
      one(aws_instance.host["target"].ebs_block_device).volume_size == 30
    )
    error_message = "시험 사양이 다릅니다."
  }
  assert {
    condition = alltrue([for host in aws_instance.host :
      host.instance_initiated_shutdown_behavior == "terminate" &&
      host.metadata_options[0].http_tokens == "required" &&
      host.metadata_options[0].http_put_response_hop_limit == 1 &&
      alltrue([for disk in concat(host.root_block_device, tolist(host.ebs_block_device)) :
        disk.encrypted && disk.delete_on_termination && disk.volume_type == "gp3"
      ])
    ])
    error_message = "종료 시 디스크 정리와 서버 역할 보호 설정을 점검하세요."
  }
  assert {
    condition = (
      length(aws_security_group.host["runner"].ingress) == 0 &&
      length(aws_security_group.host["target"].ingress) == 1 &&
      alltrue([for rule in aws_security_group.host["target"].ingress :
        rule.protocol == "tcp" && rule.from_port == 18443 && rule.to_port == 18443 &&
        one(rule.cidr_blocks) == "10.74.3.11/32" && rule.self != true &&
        length(coalesce(rule.ipv6_cidr_blocks, [])) == 0 &&
        length(coalesce(rule.security_groups, [])) == 0 &&
        length(coalesce(rule.prefix_list_ids, [])) == 0
      ])
    )
    error_message = "실행기만 대상의 TLS 포트에 연결해야 합니다."
  }
  assert {
    condition = (
      !strcontains(aws_iam_role_policy.host["runner"].policy, "ecr:") &&
      strcontains(aws_iam_role_policy.host["target"].policy, "ecr:BatchGetImage") &&
      alltrue([for policy in aws_iam_role_policy.host : !can(regex("ssm:Get|ses:|s3:|ecr:Put", policy.policy))])
    )
    error_message = "시험 서버가 운영 비밀값이나 백업에 접근해서는 안 됩니다."
  }
}

run "reject_production_name" {
  command = plan
  variables { run_id = "prod" }
  expect_failures = [var.run_id]
}

# 실행자에게 위임한 역할 생성 권한이 시험 EC2의 권한 범위까지 넓히지 않도록 한다.
run "runtime_boundary" {
  command = plan
  assert {
    condition = (
      aws_ecr_repository.run.name == "baton-load-ac133abc" &&
      aws_ecr_repository.run.image_tag_mutability == "IMMUTABLE" &&
      aws_ecr_repository.run.force_delete &&
      one(aws_ecr_repository.run.encryption_configuration).encryption_type == "AES256"
    )
    error_message = "이번 실행의 암호화된 임시 저장소만 만들고 태그 덮어쓰기를 차단합니다."
  }
  assert {
    condition = (
      length(jsondecode(aws_iam_role_policy.host["runner"].policy).Statement) == 1 &&
      length(jsondecode(aws_iam_role_policy.host["target"].policy).Statement) == 3 &&
      jsondecode(aws_iam_role_policy.host["target"].policy).Statement[2] == {
        Effect    = "Allow"
        Action    = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"]
        Resource  = ["arn:aws:ecr:ap-northeast-2:123456789012:repository/baton-load-ac133abc"]
        Condition = { StringEquals = { "aws:ResourceTag/LoadRun" = "baton-load-ac133abc" } }
      }
    )
    error_message = "대상은 태그까지 일치하는 단일 시험 저장소만 읽어야 합니다."
  }
  assert {
    condition     = alltrue([for role in aws_iam_role.host : role.permissions_boundary == var.runtime_boundary_arn])
    error_message = "두 시험 역할에 모두 지정한 권한 경계를 적용해야 합니다."
  }
}

run "reject_foreign_boundary" {
  command = plan
  variables { runtime_boundary_arn = "arn:aws:iam::111111111111:policy/BatonLoadRuntimeBoundary" }
  expect_failures = [var.runtime_boundary_arn]
}

run "reject_other_boundary" {
  command = plan
  variables { runtime_boundary_arn = "arn:aws:iam::123456789012:policy/another" }
  expect_failures = [var.runtime_boundary_arn]
}
