# 배포 대상별로 이미지를 분리하고 커밋 SHA 태그 덮어쓰기를 막는다.
resource "aws_ecr_repository" "app" {
  for_each = toset(["backend", "frontend"])

  name                 = "baton-${each.key}"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false

  image_scanning_configuration {
    scan_on_push = true
  }
}

# 태그가 있는 복귀 대상은 보존한다. 각 저장소에서 태그 없는 레이어 묶음만 정리한다.
resource "aws_ecr_lifecycle_policy" "app" {
  for_each   = aws_ecr_repository.app
  repository = each.value.name

  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Expire untagged images after 14 days"
      selection = {
        tagStatus   = "untagged"
        countType   = "sinceImagePushed"
        countUnit   = "days"
        countNumber = 14
      }
      action = { type = "expire" }
    }]
  })
}

output "repository_urls" {
  description = "5단계에서 앱별로 사용할 ECR 주소"
  value       = { for name, repo in aws_ecr_repository.app : name => repo.repository_url }
}
