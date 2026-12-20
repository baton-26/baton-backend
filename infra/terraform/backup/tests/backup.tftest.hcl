mock_provider "aws" {
  mock_resource "aws_s3_bucket" {
    defaults = { id = "baton-prod-postgres-123456789012-apne2" }
  }
}

variables {
  aws_account_id = "123456789012"
  retention_days = 7
}

run "private_backup" {
  command = plan

  assert {
    condition = (
      !aws_s3_bucket.backup.force_destroy &&
      aws_s3_bucket_public_access_block.backup.block_public_acls &&
      aws_s3_bucket_public_access_block.backup.block_public_policy &&
      aws_s3_bucket_public_access_block.backup.ignore_public_acls &&
      aws_s3_bucket_public_access_block.backup.restrict_public_buckets &&
      aws_s3_bucket_versioning.backup.versioning_configuration[0].status == "Enabled" &&
      one(one(aws_s3_bucket_server_side_encryption_configuration.backup.rule).apply_server_side_encryption_by_default).sse_algorithm == "AES256"
    )
    error_message = "비공개, 암호화, 버전 관리, 삭제 보호 설정을 확인하세요."
  }

  assert {
    condition = (
      jsondecode(aws_s3_bucket_policy.backup.policy).Statement[0].Condition.Bool["aws:SecureTransport"] == "false" &&
      jsondecode(aws_s3_bucket_policy.backup.policy).Statement[1].Condition.StringNotEquals["s3:if-none-match"] == "*" &&
      contains(jsondecode(aws_s3_bucket_policy.backup.policy).Statement[2].Action, "s3:DeleteObjectVersion") &&
      alltrue([for s in jsondecode(aws_iam_role_policy.writer.policy).Statement : contains(["s3:PutObject", "s3:GetObject"], s.Action)]) &&
      endswith(jsondecode(aws_iam_role_policy.writer.policy).Statement[1].Resource, "/wal/*") &&
      alltrue([for s in jsondecode(aws_iam_policy.restore.policy).Statement : contains(["s3:GetObject", "s3:ListBucket"], s.Action)])
    )
    error_message = "암호화 전송, 덮어쓰기 방지 또는 백업·복구 권한을 확인하세요."
  }

  assert {
    condition = alltrue([for r in aws_s3_bucket_lifecycle_configuration.backup.rule :
      r.id == "remove-expired-markers" || try(one(r.expiration).days == (r.id == "expire-wal" ? 9 : 7), false)
    ])
    error_message = "WAL 보존 여유 기간을 확인하세요."
  }
}

run "reject_unsafe_retention" {
  command = plan
  variables {
    retention_days = 1
  }
  expect_failures = [var.retention_days]
}
