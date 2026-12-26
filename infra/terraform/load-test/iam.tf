# 시험 실행자가 역할을 만들 때 관리자가 지정한 권한 상한을 함께 적용할 수 있다.
variable "runtime_boundary_arn" {
  type        = string
  default     = null
  description = "이번 시험의 EC2 두 역할에 지정할 임시 IAM 권한 경계의 ARN"
  validation {
    condition = var.runtime_boundary_arn == null ? true : startswith(
      var.runtime_boundary_arn, "arn:aws:iam::${var.aws_account_id}:policy/"
    )
    error_message = "시험 계정의 고객 관리형 정책만 권한 경계로 지정할 수 있습니다."
  }
}

# 실행기에는 SSM 채널만, 대상에만 두 앱의 ECR 이미지 읽기를 추가한다.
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

resource "aws_iam_role_policy" "host" {
  for_each = local.hosts
  name     = "test-runtime"
  role     = aws_iam_role.host[each.key].id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([{
      Effect = "Allow"
      Action = [
        "ssm:UpdateInstanceInformation",
        "ssmmessages:CreateControlChannel", "ssmmessages:OpenControlChannel",
        "ssmmessages:CreateDataChannel", "ssmmessages:OpenDataChannel"
      ]
      Resource = "*"
      }], each.key == "target" ? [
      {
        Effect   = "Allow"
        Action   = ["ecr:GetAuthorizationToken"]
        Resource = ["*"]
      },
      {
        Effect = "Allow"
        Action = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"]
        Resource = [for service in ["backend", "frontend"] :
          "arn:aws:ecr:ap-northeast-2:${var.aws_account_id}:repository/baton-${service}"
        ]
      }
    ] : [])
  })
}

resource "aws_iam_instance_profile" "host" {
  for_each = local.hosts
  name     = aws_iam_role.host[each.key].name
  role     = aws_iam_role.host[each.key].name
}
