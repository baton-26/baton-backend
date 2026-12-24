# 같은 원본 저장소의 PR이라도 보호된 develop의 재사용 워크플로만 조회할 수 있다.
# release 전용 배포 역할과 해당 역할의 신뢰 정책은 변경하지 않는다.
resource "aws_iam_role" "backup_check" {
  name = "baton-prod-backup-check"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "ReleasePullRequest"
        Effect    = "Allow"
        Action    = "sts:AssumeRoleWithWebIdentity"
        Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
        Condition = {
          StringEquals = {
            "token.actions.githubusercontent.com:aud"              = "sts.amazonaws.com"
            "token.actions.githubusercontent.com:sub"              = "repo:${local.github_repositories.backend}:pull_request"
            "token.actions.githubusercontent.com:job_workflow_ref" = "baton-26/baton-backend/.github/workflows/backup-health.yml@refs/heads/develop"
          }
          StringLike = { "token.actions.githubusercontent.com:ref" = "refs/pull/*/merge" }
        }
      },
      {
        Sid       = "BackendRelease"
        Effect    = "Allow"
        Action    = "sts:AssumeRoleWithWebIdentity"
        Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
        Condition = {
          StringEquals = {
            "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
            "token.actions.githubusercontent.com:sub" = "repo:${local.github_repositories.backend}:ref:refs/heads/release"
          }
        }
      }
    ]
  })
}

# 기존 사용자 지정 지표는 개별 ARN으로 제한할 수 없어 API 하나와 서울 리전으로 제한한다.
resource "aws_iam_role_policy" "backup_check" {
  name = "baton-read-backup-health"
  role = aws_iam_role.backup_check.name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "cloudwatch:GetMetricData"
      Resource  = "*"
      Condition = { StringEquals = { "aws:RequestedRegion" = "ap-northeast-2" } }
    }]
  })
}

output "backup_check_role_arn" {
  description = "백엔드 원본 저장소의 BATON_BACKUP_CHECK_ROLE_ARN 변수"
  value       = aws_iam_role.backup_check.arn
}
