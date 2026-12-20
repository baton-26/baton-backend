# 보관 기간은 운영자가 복구 목표와 개인정보 정책을 검토한 뒤 지정한다.
variable "retention_days" {
  description = "기본 백업과 덤프의 보관 일수. WAL은 이틀 더 보관한다."
  type        = number
  nullable    = false
  validation {
    condition     = var.retention_days >= 2 && var.retention_days <= 365 && floor(var.retention_days) == var.retention_days
    error_message = "보관 기간은 2~365일 사이의 정수여야 합니다."
  }
}

locals {
  bucket = "baton-prod-postgres-${var.aws_account_id}-apne2"
  arn    = "arn:aws:s3:::${local.bucket}"
  role   = "baton-prod-ec2"
  prefix = "postgres/v1"
}

resource "aws_s3_bucket" "backup" {
  bucket        = local.bucket
  force_destroy = false

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_s3_bucket_public_access_block" "backup" {
  bucket                  = aws_s3_bucket.backup.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "backup" {
  bucket = aws_s3_bucket.backup.id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "backup" {
  bucket = aws_s3_bucket.backup.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_versioning" "backup" {
  bucket = aws_s3_bucket.backup.id
  versioning_configuration {
    status = "Enabled"
  }
}

# WAL이 먼저 만료되어 가장 오래된 기본 백업을 쓸 수 없는 구간을 피한다.
resource "aws_s3_bucket_lifecycle_configuration" "backup" {
  bucket = aws_s3_bucket_versioning.backup.bucket

  dynamic "rule" {
    for_each = { base = var.retention_days, dump = var.retention_days, wal = var.retention_days + 2 }
    content {
      id     = "expire-${rule.key}"
      status = "Enabled"
      filter {
        prefix = "${local.prefix}/${rule.key}/"
      }
      expiration {
        days = rule.value
      }
      noncurrent_version_expiration {
        noncurrent_days = 1
      }
    }
  }

  rule {
    id     = "remove-expired-markers"
    status = "Enabled"
    filter {
      prefix = "${local.prefix}/"
    }
    expiration {
      expired_object_delete_marker = true
    }
  }
}

resource "aws_s3_bucket_policy" "backup" {
  bucket     = aws_s3_bucket.backup.id
  depends_on = [aws_s3_bucket_public_access_block.backup]
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "RequireTransportSecurity"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource  = [local.arn, "${local.arn}/*"]
        Condition = { Bool = { "aws:SecureTransport" = "false" } }
      },
      {
        # 모든 백업은 단일 PUT 또는 독립된 조각으로 저장한다. 같은 키를 덮어쓸 수 없다.
        Sid       = "RequireCreateOnly"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:PutObject"
        Resource  = "${local.arn}/*"
        Condition = { StringNotEquals = { "s3:if-none-match" = "*" } }
      },
      {
        Sid       = "PreventServerDeletion"
        Effect    = "Deny"
        Principal = "*"
        Action    = ["s3:DeleteObject", "s3:DeleteObjectVersion", "s3:DeleteBucket", "s3:PutLifecycleConfiguration"]
        Resource  = [local.arn, "${local.arn}/*"]
        Condition = { ArnEquals = { "aws:PrincipalArn" = "arn:aws:iam::${var.aws_account_id}:role/${local.role}" } }
      }
    ]
  })
}

# 서버는 새 객체를 쓰고 WAL 재전송 충돌이 있을 때만 이전 WAL의 체크섬을 대조한다.
resource "aws_iam_role_policy" "writer" {
  name       = "baton-prod-postgres-archive"
  role       = local.role
  depends_on = [aws_s3_bucket_policy.backup, aws_s3_bucket_server_side_encryption_configuration.backup, aws_s3_bucket_versioning.backup]
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect    = "Allow"
        Action    = "s3:PutObject"
        Resource  = [for kind in ["base", "dump", "wal"] : "${local.arn}/${local.prefix}/${kind}/*"]
        Condition = { StringEquals = { "s3:if-none-match" = "*" } }
      },
      {
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = "${local.arn}/${local.prefix}/wal/*"
      }
    ]
  })
}

# 승인한 복구 작업에만 한시적으로 연결한다. 운영 EC2와 GitHub 역할에는 연결하지 않는다.
resource "aws_iam_policy" "restore" {
  name = "baton-prod-postgres-restore"
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect    = "Allow"
        Action    = "s3:ListBucket"
        Resource  = local.arn
        Condition = { StringLike = { "s3:prefix" = "${local.prefix}/*" } }
      },
      {
        Effect   = "Allow"
        Action   = "s3:GetObject"
        Resource = "${local.arn}/${local.prefix}/*"
      }
    ]
  })
}

output "backup_bucket" {
  value = aws_s3_bucket.backup.id
}

output "restore_policy_arn" {
  value = aws_iam_policy.restore.arn
}
