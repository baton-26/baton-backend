# 두 앱의 이전·후보 이미지를 하나의 시험 저장소에 넣는다. 재실행 시에는 새 실행 번호를 사용한다.
resource "aws_ecr_repository" "run" {
  name                 = local.name
  image_tag_mutability = "IMMUTABLE"
  # 이 모듈이 만든 시험 저장소만 destroy할 때 이미지와 함께 비운다.
  force_delete = true
  encryption_configuration {
    encryption_type = "AES256"
  }
}

# 이미지 게시와 SSM 명령 전에 호출자의 계정, 리전, 실행 번호와 대조한다.
output "test_repository" {
  value = aws_ecr_repository.run.repository_url
}
