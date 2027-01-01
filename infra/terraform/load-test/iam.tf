# 역할에 권한 상한을 생략하거나 다른 정책으로 바꿀 수 없도록 한다.
variable "runtime_boundary_arn" {
  type        = string
  nullable    = false
  description = "적용 전에 운영자가 확인한 시험 역할용 권한 경계 ARN"
  validation {
    condition     = var.runtime_boundary_arn == "arn:aws:iam::${var.aws_account_id}:policy/BatonLoadRuntimeBoundary"
    error_message = "같은 계정의 BatonLoadRuntimeBoundary를 지정해야 합니다."
  }
}

# 실행기에는 SSM 채널만, 대상에만 이번 실행의 ECR 이미지 읽기를 추가한다.
resource "aws_iam_role" "host" {
  for_each             = local.hosts
  name                 = "${local.name}-${each.key}"
  permissions_boundary = var.runtime_boundary_arn
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

# 인증 토큰 발급과 저장소 읽기를 분리한다. 각 실행에서 만든 비공개 저장소만 읽는다.
locals {
  host_ssm = {
    Effect = "Allow"
    Action = [
      "ssm:UpdateInstanceInformation",
      "ssmmessages:CreateControlChannel", "ssmmessages:OpenControlChannel",
      "ssmmessages:CreateDataChannel", "ssmmessages:OpenDataChannel"
    ]
    Resource = "*"
  }
  target_ecr = [
    {
      Effect   = "Allow"
      Action   = ["ecr:GetAuthorizationToken"]
      Resource = "*"
    },
    {
      Effect   = "Allow"
      Action   = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"]
      Resource = ["arn:aws:ecr:ap-northeast-2:${var.aws_account_id}:repository/${aws_ecr_repository.run.name}"]
      Condition = {
        StringEquals = { "aws:ResourceTag/LoadRun" = local.name }
      }
    }
  ]
}

resource "aws_iam_role_policy" "host" {
  for_each = local.hosts
  name     = "test-runtime"
  role     = aws_iam_role.host[each.key].id
  policy = jsonencode({
    Version   = "2012-10-17"
    Statement = concat([local.host_ssm], [for grant in local.target_ecr : grant if each.key == "target"])
  })
}

resource "aws_iam_instance_profile" "host" {
  for_each = local.hosts
  name     = aws_iam_role.host[each.key].name
  role     = aws_iam_role.host[each.key].name
}
