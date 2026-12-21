# 실계정과 통신하지 않고 재구축 서버의 경계와 자동 정리 설정을 검증한다.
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
  aws_account_id = "123456789012"
  ubuntu_ami_id  = "ami-0123456789abcdef0"
  run_id         = "ac133abc"
}

run "guardrails" {
  command = plan

  assert {
    condition = (
      aws_instance.host.instance_type == "t3.medium" &&
      aws_instance.host.root_block_device[0].volume_size == 20 &&
      one(aws_instance.host.ebs_block_device).volume_size == 30 &&
      aws_instance.host.instance_initiated_shutdown_behavior == "terminate" &&
      aws_instance.host.metadata_options[0].http_tokens == "required" &&
      aws_instance.host.metadata_options[0].http_put_response_hop_limit == 1 &&
      alltrue([for disk in concat(aws_instance.host.root_block_device, tolist(aws_instance.host.ebs_block_device)) :
        disk.encrypted && disk.delete_on_termination && disk.volume_type == "gp3"
      ])
    )
    error_message = "서버 사양, 암호화, 자동 삭제 설정을 확인하세요."
  }
  assert {
    condition = (
      length(aws_security_group.host.ingress) == 0 &&
      length(aws_security_group.host.egress) == 2 &&
      alltrue([for rule in aws_security_group.host.egress :
      rule.protocol == "tcp" && rule.from_port == rule.to_port && contains([80, 443], rule.to_port)]) &&
      aws_iam_role.host.permissions_boundary == aws_iam_role_policy_attachment.host.policy_arn &&
      endswith(aws_iam_role.host.permissions_boundary, "/BatonRebuildHostac133abc")
    )
    error_message = "격리망과 훈련 전용 권한을 확인하세요."
  }
}

run "invalid_name" {
  command = plan
  variables { run_id = "prod" }
  expect_failures = [var.run_id]
}
