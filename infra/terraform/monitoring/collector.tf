resource "aws_cloudwatch_log_group" "summary" {
  name              = "/baton/prod/monitoring"
  retention_in_days = 14
}

resource "aws_cloudwatch_log_stream" "summary" {
  name           = var.instance_id
  log_group_name = aws_cloudwatch_log_group.summary.name
}

# EC2에서 다른 서비스의 지표·로그나 운영자 전화번호에 접근하지 않는다.
resource "aws_iam_role_policy" "collector" {
  role = "baton-prod-ec2"
  name = "baton-prod-monitoring"
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = "cloudwatch:PutMetricData"
        Resource = "*"
        Condition = {
          StringEquals = { "cloudwatch:namespace" = local.namespace, "aws:RequestedRegion" = "ap-northeast-2" }
        }
      },
      {
        Effect   = "Allow"
        Action   = "logs:PutLogEvents"
        Resource = aws_cloudwatch_log_stream.summary.arn
      }
    ]
  })
}
