terraform {
  # EC2와 다른 키를 사용한다. DNS 변경이 컴퓨팅 리소스의 변경을 포함하지 않게 한다.
  backend "s3" {
    key          = "prod/dns.tfstate"
    region       = "ap-northeast-2"
    encrypt      = true
    use_lockfile = true
  }

  required_version = ">= 1.10.0, < 2.0.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

variable "aws_account_id" {
  type        = string
  description = "바톤 AWS 계정 번호"
  nullable    = false
  validation {
    condition     = can(regex("^[0-9]{12}$", var.aws_account_id))
    error_message = "바톤 계정의 12자리 번호를 지정하세요."
  }
}

provider "aws" {
  region              = "ap-northeast-2"
  allowed_account_ids = [var.aws_account_id]
  default_tags {
    tags = { Project = "baton", Environment = "prod", ManagedBy = "Terraform" }
  }
}
