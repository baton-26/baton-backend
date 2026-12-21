# 실행기에는 SSM 채널만, 대상에만 두 앱의 ECR 이미지 읽기를 추가한다.
resource "aws_iam_role" "host" {
  for_each = local.hosts
  name     = "${local.name}-${each.key}"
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
