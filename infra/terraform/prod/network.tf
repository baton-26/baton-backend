# 단일 서버와 데이터 EBS를 같은 가용 영역에 둔다. 기존 기본 VPC는 건드리지 않는다.
resource "aws_vpc" "main" {
  cidr_block           = "10.26.0.0/16"
  enable_dns_support   = true
  enable_dns_hostnames = true

  tags = { Name = "baton-prod" }
}

resource "aws_subnet" "public" {
  vpc_id                  = aws_vpc.main.id
  cidr_block              = "10.26.1.0/24"
  availability_zone       = "ap-northeast-2a"
  map_public_ip_on_launch = false

  tags = { Name = "baton-prod-public" }
}

resource "aws_internet_gateway" "main" {
  vpc_id = aws_vpc.main.id

  tags = { Name = "baton-prod" }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.main.id

  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.main.id
  }

  tags = { Name = "baton-prod-public" }
}

resource "aws_route_table_association" "public" {
  route_table_id = aws_route_table.public.id
  subnet_id      = aws_subnet.public.id
}

variable "enable_ses_smtp" {
  type        = bool
  description = "Allow outbound SMTP submission after SES verification"
  default     = false
}

variable "enable_public_web" {
  type        = bool
  default     = false
  nullable    = false
  description = "Nginx 준비 후 80/443만 공개한다. DNS 전환은 별도다."
}

resource "aws_security_group" "server" {
  name        = "baton-prod-server"
  description = "SSM management only until the HTTPS cutover"
  vpc_id      = aws_vpc.main.id

  # 해제할 때도 빈 목록으로 명시해 기존 수신 규칙을 제거한다.
  ingress = [for port in(var.enable_public_web ? [80, 443] : []) : {
    description      = "Baton web ${port}"
    from_port        = port
    to_port          = port
    protocol         = "tcp"
    cidr_blocks      = ["0.0.0.0/0"]
    ipv6_cidr_blocks = []
    prefix_list_ids  = []
    security_groups  = []
    self             = false
  }]

  # SES의 주소는 고정되지 않는다. 메일을 사용할 때만 발신 포트를 열고 앱은 TLS 서버 이름을 검증한다.
  dynamic "egress" {
    for_each = var.enable_ses_smtp ? [1] : []
    content {
      description = "SMTP submission for SES with STARTTLS"
      from_port   = 587
      to_port     = 587
      protocol    = "tcp"
      cidr_blocks = ["0.0.0.0/0"]
    }
  }

  egress {
    description = "SSM, ECR and HTTPS downloads"
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  egress {
    description = "Ubuntu package mirrors"
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

# 첫 부팅에서 패키지를 내려받을 수 있게 고정 IP를 먼저 연결한다.
resource "aws_network_interface" "server" {
  subnet_id       = aws_subnet.public.id
  security_groups = [aws_security_group.server.id]

  tags = { Name = "baton-prod-server" }
}

resource "aws_eip" "server" {
  domain            = "vpc"
  network_interface = aws_network_interface.server.id
  depends_on        = [aws_route_table_association.public]

  tags = { Name = "baton-prod-server" }
}
