variable "instance_id" {
  type        = string
  nullable    = false
  description = "운영 EC2 ID. 교체 시 수집기 설치와 함께 바꾼다."
  validation {
    condition     = can(regex("^i-[a-f0-9]{17}$", var.instance_id))
    error_message = "운영 서버의 인스턴스 ID를 확인하세요."
  }
}

variable "enable_sms" {
  type        = bool
  default     = false
  nullable    = false
  description = "운영자 번호 등록, 경보 상태 확인과 발송 승인 후 켠다."
}

locals {
  namespace = "Baton/Production"
  prefix    = "baton-prod-ops"
  # 지속적인 이상만 통지한다. T3 기본 지표는 5분 단위, 상태 검사는 1분 단위다.
  ec2 = {
    StatusCheckFailed = { label = "EC2 상태 검사", limit = 1, periods = 2, period = 60 }
    CPUUtilization    = { label = "CPU 사용률", limit = 85, periods = 3, period = 300 }
    CPUCreditBalance  = { label = "CPU 크레딧", limit = 10, periods = 3, period = 300 }
  }
  # 한 대의 호스트만 수집한다. URL·사용자 ID·컨테이너 ID를 차원으로 추가하지 않는다.
  host = {
    CollectorHealthy = { label = "감시 수집기", limit = 1, periods = 3 }
    RootUsed         = { label = "루트 디스크", limit = 80, periods = 5 }
    DataUsed         = { label = "데이터 디스크", limit = 80, periods = 5 }
    MemoryUsed       = { label = "메모리 사용률", limit = 90, periods = 5 }
    NginxHealthy     = { label = "Nginx", limit = 1, periods = 3 }
    FrontendHealthy  = { label = "프런트엔드", limit = 1, periods = 3 }
    BackendHealthy   = { label = "백엔드", limit = 1, periods = 3 }
    PostgresHealthy  = { label = "PostgreSQL", limit = 1, periods = 2 }
    RedisHealthy     = { label = "Redis", limit = 1, periods = 2 }
    WebHealthy       = { label = "홈페이지 응답", limit = 1, periods = 3 }
    ApiHealthy       = { label = "API 응답", limit = 1, periods = 3 }
    ApiLatencyMs     = { label = "API 지연", limit = 2000, periods = 3 }
    Http5xx          = { label = "HTTP 5xx 급증", limit = 5, periods = 2 }
    BackupHealthy    = { label = "DB 백업 검사", limit = 1, periods = 2 }
    WalHealthy       = { label = "WAL 전송", limit = 1, periods = 2 }
    TlsDays          = { label = "HTTPS 인증서", limit = 14, periods = 2 }
  }
  rules  = merge(local.ec2, local.host)
  labels = { for metric, rule in local.rules : "${local.prefix}-${metric}" => rule.label }
}

resource "aws_cloudwatch_metric_alarm" "operational" {
  for_each            = local.rules
  alarm_name          = "${local.prefix}-${each.key}"
  namespace           = contains(keys(local.ec2), each.key) ? "AWS/EC2" : local.namespace
  metric_name         = each.key
  dimensions          = { InstanceId = var.instance_id }
  statistic           = each.key == "CPUUtilization" ? "Average" : "Maximum"
  period              = lookup(each.value, "period", 60)
  evaluation_periods  = each.value.periods
  datapoints_to_alarm = each.value.periods
  threshold           = each.value.limit
  comparison_operator = endswith(each.key, "Healthy") || contains(["TlsDays", "CPUCreditBalance"], each.key) ? "LessThanThreshold" : "GreaterThanOrEqualToThreshold"

  # 정지한 서버는 상태 지표도 멈춘다. 수집기 한 곳에서 누락을 감지하고 다른 경보는 기존 상태를 지킨다.
  treat_missing_data = each.key == "CollectorHealthy" ? "breaching" : "ignore"
  actions_enabled    = var.enable_sms
  alarm_actions      = [aws_sns_topic.events.arn]
  ok_actions         = [aws_sns_topic.events.arn]
  depends_on         = [aws_sns_topic_subscription.handler]
}

# 고장 난 문자 경로로 다시 알리지 않는다. 운영자가 CloudWatch에서 확인할 수 있는 별도 경보다.
locals {
  delivery = {
    Function = { namespace = "AWS/Lambda", metric = "Errors", dimensions = { FunctionName = aws_lambda_function.handler.function_name } }
    Events   = { namespace = "AWS/SNS", metric = "NumberOfNotificationsFailed", dimensions = { TopicName = aws_sns_topic.events.name } }
    Sms      = { namespace = "AWS/SNS", metric = "NumberOfNotificationsFailed", dimensions = { TopicName = aws_sns_topic.sms.name } }
  }
}

resource "aws_cloudwatch_metric_alarm" "delivery" {
  for_each            = local.delivery
  alarm_name          = "${local.prefix}-Delivery${each.key}"
  namespace           = each.value.namespace
  metric_name         = each.value.metric
  dimensions          = each.value.dimensions
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  threshold           = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  actions_enabled     = false
}
