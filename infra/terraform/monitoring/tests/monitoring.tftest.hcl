mock_provider "aws" {
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::123456789012:role/baton-prod-ops-notify" }
  }
  mock_resource "aws_lambda_function" {
    defaults = { arn = "arn:aws:lambda:ap-northeast-2:123456789012:function:baton-prod-ops-notify" }
  }
  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:ap-northeast-2:123456789012:log-group:/aws/lambda/baton-prod-ops-notify" }
  }
  mock_resource "aws_cloudwatch_log_stream" {
    defaults = { arn = "arn:aws:logs:ap-northeast-2:123456789012:log-group:/baton/prod/monitoring:log-stream:i-0123456789abcdef0" }
  }
}

override_resource {
  target = aws_sns_topic.events
  values = { arn = "arn:aws:sns:ap-northeast-2:123456789012:baton-prod-ops-events" }
}

override_resource {
  target = aws_sns_topic.sms
  values = { arn = "arn:aws:sns:ap-northeast-2:123456789012:baton-prod-ops-sms" }
}

variables {
  instance_id    = "i-0123456789abcdef0"
  aws_account_id = "123456789012"
}

run "standby" {
  command = plan
  assert {
    condition = (
      length(aws_cloudwatch_metric_alarm.operational) == 19 &&
      aws_lambda_function.handler.environment[0].variables["SMS_ENABLED"] == "false" &&
      alltrue([for a in aws_cloudwatch_metric_alarm.operational :
        !a.actions_enabled && a.dimensions["InstanceId"] == var.instance_id &&
        a.datapoints_to_alarm == a.evaluation_periods && a.evaluation_periods >= 2
      ]) &&
      aws_cloudwatch_metric_alarm.operational["CollectorHealthy"].treat_missing_data == "breaching" &&
      aws_cloudwatch_metric_alarm.operational["TlsDays"].treat_missing_data == "ignore" &&
      aws_cloudwatch_metric_alarm.operational["CPUCreditBalance"].period == 300 &&
      aws_cloudwatch_metric_alarm.operational["BackupHealthy"].comparison_operator == "LessThanThreshold" &&
      aws_cloudwatch_metric_alarm.operational["Http5xx"].comparison_operator == "GreaterThanOrEqualToThreshold"
    )
    error_message = "기본 전송 차단, 기존 서버 차원, 연속 감지, 결측과 임계값 방향을 확인하세요."
  }
}

run "enabled" {
  command = apply
  variables { enable_sms = true }
  assert {
    condition = (
      alltrue([for a in aws_cloudwatch_metric_alarm.operational :
        a.actions_enabled && one(a.alarm_actions) == aws_sns_topic.events.arn &&
        one(a.ok_actions) == aws_sns_topic.events.arn &&
        contains(keys(jsondecode(aws_lambda_function.handler.environment[0].variables["ALARM_LABELS"])), a.alarm_name)
      ]) &&
      alltrue([for a in aws_cloudwatch_metric_alarm.delivery : !a.actions_enabled]) &&
      aws_sns_topic_subscription.handler.protocol == "lambda" &&
      aws_lambda_permission.events.source_arn == aws_sns_topic.events.arn &&
      aws_lambda_permission.events.source_account == var.aws_account_id &&
      aws_lambda_function.handler.environment[0].variables["SMS_ENABLED"] == "true" &&
      aws_lambda_function.handler.environment[0].variables["SMS_TOPIC"] == aws_sns_topic.sms.arn
    )
    error_message = "장애와 복구만 경보 토픽으로 보내고 발송 실패가 반복 호출을 일으키지 않아야 합니다."
  }
  assert {
    condition = (
      jsondecode(aws_iam_role_policy.notification.policy).Statement[0].Resource == aws_sns_topic.sms.arn &&
      length(jsondecode(aws_sns_topic_policy.events.policy).Statement[0].Condition.ArnEquals["aws:SourceArn"]) == 19 &&
      length(aws_sns_topic_policy.events.policy) < 8192 &&
      jsondecode(aws_sns_topic_policy.sms.policy).Statement[0].Condition.ArnNotEquals["aws:PrincipalArn"] == aws_iam_role.notification.arn &&
      jsondecode(aws_sns_topic_policy.sms.policy).Statement[1].Condition.StringNotEquals["sns:Protocol"] == "sms" &&
      jsondecode(aws_iam_role_policy.collector.policy).Statement[0].Condition.StringEquals["cloudwatch:namespace"] == "Baton/Production" &&
      jsondecode(aws_iam_role_policy.collector.policy).Statement[1].Resource == aws_cloudwatch_log_stream.summary.arn &&
      !strcontains(aws_iam_role_policy.collector.policy, "sns:") &&
      aws_cloudwatch_log_group.summary.retention_in_days == 14 &&
      aws_cloudwatch_log_group.notification.retention_in_days == 14
    )
    error_message = "토픽별 권한 제한, 로그 보관 기간 또는 호스트의 쓰기 범위를 확인하세요."
  }
}

run "reject_wrong_instance" {
  command = plan
  variables { instance_id = "*" }
  expect_failures = [var.instance_id]
}
