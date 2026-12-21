terraform {
  # 한 시험마다 별도 디렉터리에서 init한다. 운영 S3 백엔드와 상태를 공유하지 않는다.
  backend "local" {}
  required_version = ">= 1.10.0, < 2.0.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

variable "aws_account_id" {
  type = string
  validation {
    condition     = can(regex("^[0-9]{12}$", var.aws_account_id))
    error_message = "허용한 바톤 계정 번호가 필요합니다."
  }
}

variable "run_id" {
  type = string
  validation {
    condition     = can(regex("^[a-f0-9]{8}$", var.run_id))
    error_message = "새 8자리 소문자 16진수 식별자를 사용하세요."
  }
}

variable "ubuntu_ami_id" {
  type = string
  validation {
    condition     = can(regex("^ami-[0-9a-f]{17}$", var.ubuntu_ami_id))
    error_message = "서울 Ubuntu 24.04 LTS amd64 AMI ID가 필요합니다."
  }
}

locals {
  name = "baton-rebuild-${var.run_id}"
  # 만료 조건과 읽기 범위를 관리자가 검토한 정책 하나로 상한과 실제 권한을 함께 고정한다.
  runtime = "arn:aws:iam::${var.aws_account_id}:policy/BatonRebuildHost${var.run_id}"
}

provider "aws" {
  region              = "ap-northeast-2"
  allowed_account_ids = [var.aws_account_id]
  default_tags {
    tags = { Project = "baton", Environment = "rebuild", RebuildRun = local.name }
  }
}

# 피어링과 운영망 경로가 없는 별도 VPC에 한 대만 배치한다.
resource "aws_vpc" "test" {
  cidr_block           = "10.74.4.0/24"
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = local.name }
}

resource "aws_subnet" "test" {
  vpc_id            = aws_vpc.test.id
  cidr_block        = "10.74.4.0/26"
  availability_zone = "ap-northeast-2a"
  tags              = { Name = local.name }
}

resource "aws_internet_gateway" "test" {
  vpc_id = aws_vpc.test.id
  tags   = { Name = local.name }
}

resource "aws_route_table" "test" {
  vpc_id = aws_vpc.test.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.test.id
  }
  tags = { Name = local.name }
}

resource "aws_route_table_association" "test" {
  subnet_id      = aws_subnet.test.id
  route_table_id = aws_route_table.test.id
}

# 외부 요청을 받지 않는다. 설치와 AWS API를 위한 발신만 열고 웹 검사는 루프백으로 수행한다.
resource "aws_security_group" "host" {
  name    = local.name
  vpc_id  = aws_vpc.test.id
  ingress = []
  dynamic "egress" {
    for_each = [80, 443]
    content {
      protocol    = "tcp"
      from_port   = egress.value
      to_port     = egress.value
      cidr_blocks = ["0.0.0.0/0"]
    }
  }
  tags = { Name = local.name }
}

data "aws_ami" "ubuntu" {
  owners = ["099720109477"]
  filter {
    name   = "image-id"
    values = [var.ubuntu_ami_id]
  }
  filter {
    name   = "name"
    values = ["ubuntu/images/hvm-ssd-gp3/ubuntu-noble-24.04-amd64-server-*"]
  }
  filter {
    name   = "architecture"
    values = ["x86_64"]
  }
}

resource "aws_instance" "host" {
  ami                                  = data.aws_ami.ubuntu.id
  instance_type                        = "t3.medium"
  subnet_id                            = aws_subnet.test.id
  private_ip                           = "10.74.4.10"
  associate_public_ip_address          = true
  vpc_security_group_ids               = [aws_security_group.host.id]
  iam_instance_profile                 = aws_iam_instance_profile.host.name
  instance_initiated_shutdown_behavior = "terminate"
  user_data                            = file("${path.module}/boot.sh")
  user_data_replace_on_change          = true

  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
    instance_metadata_tags      = "disabled"
  }
  credit_specification {
    cpu_credits = "unlimited"
  }
  root_block_device {
    encrypted             = true
    delete_on_termination = true
    volume_type           = "gp3"
    volume_size           = 20
  }
  # 두 디스크 모두 폐기한다. 기존 운영 디스크와 고정 IP는 입력으로도 받지 않는다.
  ebs_block_device {
    device_name           = "/dev/sdf"
    encrypted             = true
    delete_on_termination = true
    volume_type           = "gp3"
    volume_size           = 30
  }
  volume_tags = { RebuildRun = local.name, Name = local.name }
  tags        = { Name = local.name }
  depends_on  = [aws_route_table_association.test, aws_iam_role_policy_attachment.host]
}

output "target" {
  value = {
    instance = aws_instance.host.id
    disk     = one(aws_instance.host.ebs_block_device).volume_id
    vpc      = aws_vpc.test.id
    account  = var.aws_account_id
    group    = aws_security_group.host.id
  }
}
