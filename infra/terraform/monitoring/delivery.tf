locals {
  name     = "${local.prefix}-notify"
  alarm    = "arn:aws:cloudwatch:ap-northeast-2:${var.aws_account_id}:alarm:"
  code_sha = filesha256("${path.module}/../../scripts/monitoring/sms.py")
  package  = "${path.module}/build/sms-${local.code_sha}.zip"
}

# 운영자 번호는 SMS 토픽에서 직접 구독한다. 경보 JSON을 받는 토픽과 분리한다.
resource "aws_sns_topic" "events" {
  name = "${local.prefix}-events"
}

resource "aws_sns_topic" "sms" {
  name = "${local.prefix}-sms"
}

resource "aws_sns_topic_policy" "events" {
  arn = aws_sns_topic.events.arn
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "AllowListedAlarms"
        Effect    = "Allow"
        Principal = { Service = "cloudwatch.amazonaws.com" }
        Action    = "sns:Publish"
        Resource  = aws_sns_topic.events.arn
        Condition = {
          StringEquals = { "aws:SourceAccount" = var.aws_account_id }
          ArnEquals    = { "aws:SourceArn" = [for name in keys(local.labels) : "${local.alarm}${name}"] }
        }
      },
      {
        Sid       = "DenyOtherPublishers"
        Effect    = "Deny"
        Principal = "*"
        Action    = "sns:Publish"
        Resource  = aws_sns_topic.events.arn
        Condition = { ArnNotEquals = { "aws:SourceArn" = [for name in keys(local.labels) : "${local.alarm}${name}"] } }
      },
      {
        Sid       = "DenyOtherEndpoints"
        Effect    = "Deny"
        Principal = "*"
        Action    = "sns:Subscribe"
        Resource  = aws_sns_topic.events.arn
        Condition = { StringNotEquals = { "sns:Endpoint" = aws_lambda_function.handler.arn } }
      }
    ]
  })
}

resource "aws_sns_topic_policy" "sms" {
  arn = aws_sns_topic.sms.arn
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "OnlyNotificationRole"
        Effect    = "Deny"
        Principal = "*"
        Action    = "sns:Publish"
        Resource  = aws_sns_topic.sms.arn
        Condition = { ArnNotEquals = { "aws:PrincipalArn" = aws_iam_role.notification.arn } }
      },
      {
        Sid       = "OnlySmsSubscriptions"
        Effect    = "Deny"
        Principal = "*"
        Action    = "sns:Subscribe"
        Resource  = aws_sns_topic.sms.arn
        Condition = { StringNotEquals = { "sns:Protocol" = "sms" } }
      }
    ]
  })
}

resource "aws_cloudwatch_log_group" "notification" {
  name              = "/aws/lambda/${local.name}"
  retention_in_days = 14
}

resource "aws_iam_role" "notification" {
  name = local.name
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "lambda.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy" "notification" {
  role = aws_iam_role.notification.id
  name = local.name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = "sns:Publish"
        Resource = aws_sns_topic.sms.arn
      },
      {
        Effect   = "Allow"
        Action   = ["logs:CreateLogStream", "logs:PutLogEvents"]
        Resource = "${aws_cloudwatch_log_group.notification.arn}:*"
      }
    ]
  })
}

resource "aws_lambda_function" "handler" {
  function_name    = local.name
  role             = aws_iam_role.notification.arn
  runtime          = "python3.13"
  handler          = "sms.handler"
  filename         = local.package
  source_code_hash = filebase64sha256(local.package)
  memory_size      = 128
  timeout          = 15
  environment {
    variables = {
      SMS_ENABLED  = tostring(var.enable_sms)
      INPUT_TOPIC  = aws_sns_topic.events.arn
      SMS_TOPIC    = aws_sns_topic.sms.arn
      ALARM_LABELS = jsonencode(local.labels)
    }
  }
  depends_on = [aws_iam_role_policy.notification]
}

resource "aws_lambda_function_event_invoke_config" "handler" {
  function_name                = aws_lambda_function.handler.function_name
  maximum_event_age_in_seconds = 900
  maximum_retry_attempts       = 2
}

resource "aws_lambda_permission" "events" {
  statement_id   = "SubscribeAlarmEvents"
  action         = "lambda:InvokeFunction"
  function_name  = aws_lambda_function.handler.function_name
  principal      = "sns.amazonaws.com"
  source_arn     = aws_sns_topic.events.arn
  source_account = var.aws_account_id
}

resource "aws_sns_topic_subscription" "handler" {
  topic_arn  = aws_sns_topic.events.arn
  protocol   = "lambda"
  endpoint   = aws_lambda_function.handler.arn
  depends_on = [aws_lambda_permission.events, aws_sns_topic_policy.events, aws_sns_topic_policy.sms, aws_lambda_function_event_invoke_config.handler]
}

output "operator_sms_topic" {
  description = "운영자가 번호를 직접 등록하는 주제. 구독 정보는 상태 파일에 저장하지 않는다."
  value       = aws_sns_topic.sms.arn
}
