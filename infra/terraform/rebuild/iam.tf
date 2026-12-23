# 장기 키 없이 임시 인스턴스 한 대에만 부여한다. 정책 원본은 훈련 후 관리자가 삭제한다.
resource "aws_iam_role" "host" {
  name                 = local.name
  permissions_boundary = local.runtime
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy_attachment" "host" {
  role       = aws_iam_role.host.name
  policy_arn = local.runtime
}

resource "aws_iam_instance_profile" "host" {
  name = local.name
  role = aws_iam_role.host.name
}
