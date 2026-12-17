# 실제 계정이나 상태 버킷 없이 계획만 계산한다.
mock_provider "aws" {
  override_during = plan

  mock_resource "aws_s3_bucket" {
    defaults = {
      arn = "arn:aws:s3:::baton-tfstate-123456789012-ap-northeast-2"
      id  = "baton-tfstate-123456789012-ap-northeast-2"
    }
  }
}

variables {
  aws_account_id = "123456789012"
  budget_email   = "cost@example.invalid"
}

run "private_versioned_state" {
  command = plan

  assert {
    condition = (
      aws_s3_bucket.state.bucket == "baton-tfstate-123456789012-ap-northeast-2" &&
      !aws_s3_bucket.state.force_destroy &&
      aws_s3_bucket_versioning.state.versioning_configuration[0].status == "Enabled" &&
      one(aws_s3_bucket_server_side_encryption_configuration.state.rule).apply_server_side_encryption_by_default[0].sse_algorithm == "AES256"
    )
    error_message = "상태 저장소의 이름, 삭제 보호, 버전 관리와 암호화를 확인하세요."
  }

  assert {
    condition = (
      aws_s3_bucket_public_access_block.state.block_public_acls &&
      aws_s3_bucket_public_access_block.state.block_public_policy &&
      aws_s3_bucket_public_access_block.state.ignore_public_acls &&
      aws_s3_bucket_public_access_block.state.restrict_public_buckets &&
      jsondecode(aws_s3_bucket_policy.state.policy).Statement[0].Effect == "Deny" &&
      jsondecode(aws_s3_bucket_policy.state.policy).Statement[0].Condition.Bool["aws:SecureTransport"] == "false"
    )
    error_message = "퍼블릭 액세스 및 평문 요청 차단이 필요합니다."
  }

  assert {
    condition = (
      aws_budgets_budget.monthly.limit_amount == "50" &&
      aws_budgets_budget.monthly.time_unit == "MONTHLY" &&
      !one(aws_budgets_budget.monthly.cost_types).include_credit &&
      !one(aws_budgets_budget.monthly.cost_types).include_tax &&
      toset([for n in aws_budgets_budget.monthly.notification : n.threshold if n.notification_type == "ACTUAL"]) == toset([80, 100])
    )
    error_message = "월 50 USD의 세전 사용료에 80%, 100% 알림을 설정하세요."
  }
}

run "reject_malformed_account" {
  command = plan
  variables {
    aws_account_id = "not-an-account"
  }
  expect_failures = [var.aws_account_id]
}

run "reject_empty_email" {
  command = plan
  variables {
    budget_email = ""
  }
  expect_failures = [var.budget_email]
}
