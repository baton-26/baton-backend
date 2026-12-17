terraform {
  # 버킷과 접근을 허용할 계정은 로컬 .tfbackend 파일에 지정한다.
  backend "s3" {
    key          = "prod/terraform.tfstate"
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

# 로컬의 다른 AWS 프로필로 운영 리소스를 변경하는 실수를 막는다.
variable "aws_account_id" {
  description = "배포 대상인 바톤 AWS 계정 번호"
  type        = string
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
    tags = {
      Project     = "baton"
      Environment = "prod"
      ManagedBy   = "Terraform"
    }
  }
}
