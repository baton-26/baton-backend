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
    Statement = [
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
        # 비밀값은 운영자가 별도 등록한다. Terraform은 값이나 암호문을 읽지 않는다.
        Sid    = "ReadRuntimeCredentials"
        Effect = "Allow"
        Action = ["ssm:GetParameter", "ssm:GetParameters"]
        Resource = [
          for name in [
            "BATON_POSTGRES_ADMIN_PASSWORD", "BATON_DB_PASSWORD", "BATON_REDIS_PASSWORD",
            "BATON_JWT_PRIVATE_KEY", "BATON_SES_USERNAME", "BATON_SES_PASSWORD"
          ] :
          "arn:aws:ssm:ap-northeast-2:${var.aws_account_id}:parameter/baton/prod/${name}"
        ]
      }
    ]
  })
}

resource "aws_iam_instance_profile" "server" {
  name = "baton-prod-ec2"
  role = aws_iam_role.server.name
}
