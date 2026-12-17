# 두 원본은 GitHub의 변경 불가능한 조직·저장소 ID가 포함된 기본 OIDC 주체를 가정한다. 적용 전에 실제 형식을 대조한다.
locals {
  github_repositories = {
    backend  = "baton-26@351170413/baton-backend@1442095702"
    frontend = "baton-26@351170413/baton-frontend@1442096183"
  }
}

# 계정에 같은 공급자가 이미 있는지 적용 전에 확인한다. 기존 공급자를 임의로 교체하지 않는다.
resource "aws_iam_openid_connect_provider" "github" {
  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]

  lifecycle {
    prevent_destroy = true
  }
}

# 포크·PR·develop에는 배포 역할을 내주지 않는다. GitHub Environment를 쓰면 sub가 달라진다.
resource "aws_iam_role" "deploy" {
  for_each = local.github_repositories
  name     = "baton-prod-deploy-${each.key}"

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Action    = "sts:AssumeRoleWithWebIdentity"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Condition = {
        StringEquals = {
          "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
          "token.actions.githubusercontent.com:sub" = "repo:${each.value}:ref:refs/heads/release"
        }
      }
    }]
  })
}

# 서비스 이름과 실행 파일은 문서에 고정한다. 외부 입력은 전체 커밋 SHA 한 개뿐이다.
resource "aws_ssm_document" "deploy" {
  for_each        = local.github_repositories
  name            = "BatonDeploy-${each.key}"
  document_type   = "Command"
  document_format = "JSON"

  content = jsonencode({
    schemaVersion = "2.2"
    description   = "Deploy a single Baton ${each.key} image"
    parameters = {
      CommitSha = {
        type              = "String"
        allowedPattern    = "^[0-9a-f]{40}$"
        interpolationType = "ENV_VAR"
      }
    }
    mainSteps = [{
      action = "aws:runShellScript"
      name   = "deploy"
      inputs = {
        timeoutSeconds = "1200"
        runCommand     = ["exec /opt/baton/current/scripts/deploy.sh ${each.key} \"$SSM_CommitSha\""]
      }
    }]
  })
}

# 각 저장소는 자기 이미지와 전용 문서만 쓸 수 있다. 서버 설치와 비밀값 조회 권한은 주지 않는다.
resource "aws_iam_role_policy" "deploy" {
  for_each = local.github_repositories
  name     = "baton-release-${each.key}"
  role     = aws_iam_role.deploy[each.key].name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "EcrLogin"
        Effect   = "Allow"
        Action   = ["ecr:GetAuthorizationToken"]
        Resource = "*"
      },
      {
        Sid    = "PublishAppImage"
        Effect = "Allow"
        Action = [
          "ecr:BatchCheckLayerAvailability", "ecr:InitiateLayerUpload",
          "ecr:UploadLayerPart", "ecr:CompleteLayerUpload",
          "ecr:PutImage", "ecr:BatchGetImage"
        ]
        Resource = aws_ecr_repository.app[each.key].arn
      },
      {
        Sid      = "DeployApp"
        Effect   = "Allow"
        Action   = ["ssm:SendCommand"]
        Resource = [aws_ssm_document.deploy[each.key].arn, aws_instance.server.arn]
      },
      {
        # 명령 결과 조회는 리소스 ARN을 지원하지 않으므로 서울 리전으로 제한한다.
        Sid       = "CheckDeployment"
        Effect    = "Allow"
        Action    = ["ssm:GetCommandInvocation"]
        Resource  = "*"
        Condition = { StringEquals = { "aws:RequestedRegion" = "ap-northeast-2" } }
      }
    ]
  })
}

output "deploy_role_arns" {
  description = "각 원본 저장소의 BATON_DEPLOY_ROLE_ARN 변수"
  value       = { for app, role in aws_iam_role.deploy : app => role.arn }
}
