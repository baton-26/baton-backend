# 알림 주소는 상태에도 저장된다. 팀에서 관리하는 비용 알림용 주소를 사용한다.
variable "budget_email" {
  description = "AWS 사용료 알림을 받을 운영 주소"
  type        = string
  nullable    = false
  sensitive   = true

  validation {
    condition     = can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", var.budget_email))
    error_message = "유효한 비용 알림 이메일 주소를 지정하세요."
  }
}

# 크레딧이 남아 있어도 월간 사용료를 감시한다. 서버를 자동으로 중지하지 않는다.
resource "aws_budgets_budget" "monthly" {
  name         = "baton-monthly-usage"
  budget_type  = "COST"
  limit_amount = "50"
  limit_unit   = "USD"
  time_unit    = "MONTHLY"

  cost_types {
    include_credit = false
    include_tax    = false
  }

  dynamic "notification" {
    for_each = [80, 100]
    content {
      notification_type          = "ACTUAL"
      comparison_operator        = "GREATER_THAN"
      threshold                  = notification.value
      threshold_type             = "PERCENTAGE"
      subscriber_email_addresses = [var.budget_email]
    }
  }
}
