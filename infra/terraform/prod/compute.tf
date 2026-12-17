# AMI를 명시해 새 Ubuntu 이미지 출시가 서버 교체로 이어지지 않게 한다.
variable "ubuntu_ami_id" {
  description = "서울에서 검토한 Canonical Ubuntu Server 24.04 LTS amd64 AMI ID"
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^ami-[0-9a-f]{17}$", var.ubuntu_ami_id))
    error_message = "서울 리전의 Ubuntu AMI ID를 확인하세요."
  }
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

# 서버를 교체해도 데이터를 남긴다. 파괴나 교체가 필요한 변경은 계획 단계에서 차단한다.
resource "aws_ebs_volume" "data" {
  availability_zone = aws_subnet.public.availability_zone
  type              = "gp3"
  size              = 30
  encrypted         = true

  lifecycle {
    prevent_destroy = true
  }

  tags = { Name = "baton-prod-data" }
}

resource "aws_instance" "server" {
  ami                  = data.aws_ami.ubuntu.id
  instance_type        = "t3.medium"
  iam_instance_profile = aws_iam_instance_profile.server.name

  primary_network_interface {
    network_interface_id = aws_network_interface.server.id
  }

  root_block_device {
    volume_type           = "gp3"
    volume_size           = 20
    encrypted             = true
    delete_on_termination = true
    tags                  = { Name = "baton-prod-root" }
  }

  # 브리지 네트워크의 컨테이너로 메타데이터 토큰 응답이 전달되지 않도록 제한한다.
  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
    instance_metadata_tags      = "disabled"
  }

  credit_specification {
    cpu_credits = "unlimited"
  }

  user_data = templatefile("${path.module}/init.sh.tftpl", {
    data_volume_id = aws_ebs_volume.data.id
    mount_script   = file("${path.module}/mount-data.sh")
  })
  user_data_replace_on_change = true

  depends_on = [aws_eip.server, aws_iam_role_policy.server]
  tags       = { Name = "baton-prod" }
}

resource "aws_volume_attachment" "data" {
  device_name                    = "/dev/sdf"
  instance_id                    = aws_instance.server.id
  volume_id                      = aws_ebs_volume.data.id
  stop_instance_before_detaching = true
  force_detach                   = false
}

output "instance_id" {
  description = "SSM으로 접속할 서버"
  value       = aws_instance.server.id
}

output "data_volume_id" {
  description = "마운트 확인에 사용할 EBS ID"
  value       = aws_ebs_volume.data.id
}

output "public_ip" {
  description = "도메인 전환 전까지 외부 수신을 허용하지 않는 고정 IP"
  value       = aws_eip.server.public_ip
}
