locals {
  # 비밀값은 운영자가 별도로 등록한다. Terraform은 권한에 필요한 ARN만 구성한다.
  runtime_parameter_arn_prefix = "arn:aws:ssm:ap-northeast-2:${var.aws_account_id}:parameter/baton/prod"
  social_login_providers = {
    Google = var.allow_google_login_parameters
    Kakao  = var.allow_kakao_login_parameters
    Naver  = var.allow_naver_login_parameters
  }
  # 권한을 켠 제공자의 두 경로만 명시한다. 경로 전체 조회와 일괄 조회는 허용하지 않는다.
  social_login_permissions = [
    for provider, enabled in local.social_login_providers : {
      Sid    = "Read${provider}LoginCredentials"
      Effect = "Allow"
      Action = "ssm:GetParameter"
      Resource = [
        "${local.runtime_parameter_arn_prefix}/BATON_${upper(provider)}_CLIENT_ID",
        "${local.runtime_parameter_arn_prefix}/BATON_${upper(provider)}_CLIENT_SECRET"
      ]
    } if enabled
  ]
}

variable "allow_google_login_parameters" {
  description = "EC2 역할이 구글 로그인용 두 SecureString을 각각 조회하도록 허용"
  type        = bool
  default     = false
  nullable    = false
}

variable "allow_kakao_login_parameters" {
  description = "EC2 역할이 카카오 로그인용 두 SecureString을 각각 조회하도록 허용"
  type        = bool
  default     = false
  nullable    = false
}

variable "allow_naver_login_parameters" {
  description = "EC2 역할이 네이버 로그인용 두 SecureString을 각각 조회하도록 허용"
  type        = bool
  default     = false
  nullable    = false
}

resource "aws_iam_role" "server" {
  name = "baton-prod-ec2"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

# 기본 SSM 관리 정책은 모든 파라미터를 읽을 수 있다. 세션과 명령 채널 권한만 분리한다.
resource "aws_iam_role_policy" "server" {
  name = "baton-prod-runtime"
  role = aws_iam_role.server.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = concat([
      {
        Sid    = "ManageViaSSM"
        Effect = "Allow"
        Action = [
          "ssm:UpdateInstanceInformation",
          "ssmmessages:CreateControlChannel",
          "ssmmessages:CreateDataChannel",
          "ssmmessages:OpenControlChannel",
          "ssmmessages:OpenDataChannel"
        ]
        Resource = "*"
      },
      {
        Sid      = "AuthenticateToECR"
        Effect   = "Allow"
        Action   = "ecr:GetAuthorizationToken"
        Resource = "*"
      },
      {
        Sid    = "PullAppImages"
        Effect = "Allow"
        Action = [
          "ecr:BatchCheckLayerAvailability",
          "ecr:BatchGetImage",
          "ecr:GetDownloadUrlForLayer"
        ]
        Resource = [for repo in aws_ecr_repository.app : repo.arn]
      },
      {
        # 기존 DB·Redis 비밀번호 세 개에만 일괄 조회를 허용한다.
        Sid    = "ReadDatabaseCredentials"
        Effect = "Allow"
        Action = ["ssm:GetParameter", "ssm:GetParameters"]
        Resource = [
          "${local.runtime_parameter_arn_prefix}/BATON_POSTGRES_ADMIN_PASSWORD",
          "${local.runtime_parameter_arn_prefix}/BATON_DB_PASSWORD",
          "${local.runtime_parameter_arn_prefix}/BATON_REDIS_PASSWORD"
        ]
      },
      {
        Sid      = "ReadJwtSigningKey"
        Effect   = "Allow"
        Action   = "ssm:GetParameter"
        Resource = "${local.runtime_parameter_arn_prefix}/BATON_JWT_PRIVATE_KEY"
      },
      {
        # SMTP 활성화 여부는 서버에서 결정한다. 배포 스크립트는 두 값을 각각 읽는다.
        Sid    = "ReadSesSmtpCredentials"
        Effect = "Allow"
        Action = "ssm:GetParameter"
        Resource = [
          "${local.runtime_parameter_arn_prefix}/BATON_SES_USERNAME",
          "${local.runtime_parameter_arn_prefix}/BATON_SES_PASSWORD"
        ]
      }
    ], local.social_login_permissions)
  })
}

resource "aws_iam_instance_profile" "server" {
  name = "baton-prod-ec2"
  role = aws_iam_role.server.name
}
