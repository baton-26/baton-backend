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
  name = "baton-load-${var.run_id}"
  hosts = {
    target = { ip = "10.74.3.10", type = "t3.medium", root = 20 }
    runner = { ip = "10.74.3.11", type = "t3.small", root = 10 }
  }
}

provider "aws" {
  region              = "ap-northeast-2"
  allowed_account_ids = [var.aws_account_id]
  default_tags {
    tags = { Project = "baton", Environment = "load-test", LoadRun = local.name }
  }
}

# 피어링과 운영망 경로가 없는 별도 VPC에 두 서버를 배치한다.
resource "aws_vpc" "test" {
  cidr_block           = "10.74.3.0/24"
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = local.name }
}

resource "aws_subnet" "test" {
  vpc_id            = aws_vpc.test.id
  cidr_block        = "10.74.3.0/26"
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

# 대상의 유일한 수신 경로는 같은 서브넷의 실행기 주소에서 오는 시험용 TLS다.
resource "aws_security_group" "host" {
  for_each = local.hosts
  name     = "${local.name}-${each.key}"
  vpc_id   = aws_vpc.test.id
  dynamic "ingress" {
    for_each = each.key == "target" ? [1] : []
    content {
      protocol    = "tcp"
      from_port   = 18443
      to_port     = 18443
      cidr_blocks = ["${local.hosts.runner.ip}/32"]
    }
  }
  dynamic "egress" {
    for_each = each.key == "runner" ? [80, 443, 18443] : [80, 443]
    content {
      protocol    = "tcp"
      from_port   = egress.value
      to_port     = egress.value
      cidr_blocks = egress.value == 18443 ? ["${local.hosts.target.ip}/32"] : ["0.0.0.0/0"]
    }
  }
  tags = { Name = "${local.name}-${each.key}" }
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
  for_each                             = local.hosts
  ami                                  = data.aws_ami.ubuntu.id
  instance_type                        = each.value.type
  subnet_id                            = aws_subnet.test.id
  private_ip                           = each.value.ip
  associate_public_ip_address          = true
  vpc_security_group_ids               = [aws_security_group.host[each.key].id]
  iam_instance_profile                 = aws_iam_instance_profile.host[each.key].name
  instance_initiated_shutdown_behavior = "terminate"
  user_data                            = templatefile("${path.module}/boot.sh.tftpl", { role = each.key })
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
    volume_size           = each.value.root
  }
  # 운영과 달리 시험 데이터는 인스턴스 종료 시 함께 삭제한다.
  dynamic "ebs_block_device" {
    for_each = each.key == "target" ? [1] : []
    content {
      device_name           = "/dev/sdf"
      encrypted             = true
      delete_on_termination = true
      volume_type           = "gp3"
      volume_size           = 30
    }
  }
  volume_tags = { LoadRun = local.name, Name = "${local.name}-${each.key}" }
  tags        = { Name = "${local.name}-${each.key}" }
  depends_on  = [aws_route_table_association.test, aws_iam_role_policy.host]
}

output "instances" {
  value = { for key, host in aws_instance.host : key => host.id }
}

output "test_volume" {
  value = one(aws_instance.host["target"].ebs_block_device).volume_id
}
