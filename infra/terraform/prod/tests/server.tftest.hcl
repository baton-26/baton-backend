# AWS API 대신 서명된 공급자의 스키마와 가상 응답으로 검증한다.
mock_provider "aws" {
  override_during = plan

  mock_data "aws_ami" {
    defaults = { id = "ami-0123456789abcdef0" }
  }

  mock_resource "aws_ebs_volume" {
    defaults = { id = "vol-0123456789abcdef0" }
  }

  mock_resource "aws_network_interface" {
    defaults = { id = "eni-0123456789abcdef0" }
  }

  mock_resource "aws_security_group" {
    defaults = { id = "sg-0123456789abcdef0" }
  }
}

# 저장소별로 다른 ARN을 부여해 한쪽만 다운로드할 수 있는 권한 오류를 검출한다.
override_resource {
  target          = aws_ecr_repository.app["backend"]
  override_during = plan
  values          = { arn = "arn:aws:ecr:ap-northeast-2:123456789012:repository/baton-backend" }
}

override_resource {
  target          = aws_ecr_repository.app["frontend"]
  override_during = plan
  values          = { arn = "arn:aws:ecr:ap-northeast-2:123456789012:repository/baton-frontend" }
}

variables {
  aws_account_id = "123456789012"
  ubuntu_ami_id  = "ami-0123456789abcdef0"
}

run "web_only" {
  command = plan
  variables { enable_public_web = true }
  assert {
    condition = (
      toset([for rule in aws_security_group.server.ingress : rule.from_port]) == toset([80, 443]) &&
      length(aws_security_group.server.ingress) == 2 &&
      alltrue([for rule in aws_security_group.server.ingress :
        rule.from_port == rule.to_port && rule.protocol == "tcp" && one(rule.cidr_blocks) == "0.0.0.0/0"
      ])
    )
    error_message = "웹 공개 시 HTTP와 HTTPS 외의 수신을 허용할 수 없습니다."
  }
}

run "isolated_server" {
  command = plan

  # 로컬 운영 설정과 무관하게 SMTP를 사용하지 않는 경우도 검사한다.
  variables {
    enable_ses_smtp = false
  }

  assert {
    condition = (
      aws_instance.server.instance_type == "t3.medium" &&
      aws_instance.server.ami == var.ubuntu_ami_id &&
      aws_instance.server.metadata_options[0].http_tokens == "required" &&
      aws_instance.server.metadata_options[0].http_put_response_hop_limit == 1
    )
    error_message = "EC2 사양과 IMDSv2 설정을 확인하세요."
  }

  assert {
    condition = (
      length(aws_security_group.server.ingress) == 0 &&
      !aws_subnet.public.map_public_ip_on_launch &&
      aws_eip.server.network_interface == aws_instance.server.primary_network_interface[0].network_interface_id &&
      toset(aws_network_interface.server.security_groups) == toset([aws_security_group.server.id])
    )
    error_message = "수신이 닫힌 보안 그룹과 고정 IP를 같은 인터페이스에 연결하세요."
  }

  assert {
    condition = toset([
      for rule in aws_security_group.server.egress : [rule.protocol, rule.from_port, rule.to_port]
    ]) == toset([["tcp", 80, 80], ["tcp", 443, 443]])
    error_message = "SMTP를 끄면 TCP 80·443 발신만 허용해야 합니다."
  }

  assert {
    condition = (
      aws_instance.server.root_block_device[0].encrypted &&
      aws_instance.server.root_block_device[0].volume_type == "gp3" &&
      aws_instance.server.root_block_device[0].volume_size == 20 &&
      aws_ebs_volume.data.encrypted && aws_ebs_volume.data.type == "gp3" &&
      aws_ebs_volume.data.size == 30 &&
      aws_ebs_volume.data.availability_zone == aws_subnet.public.availability_zone &&
      aws_volume_attachment.data.volume_id == aws_ebs_volume.data.id &&
      aws_volume_attachment.data.stop_instance_before_detaching && !aws_volume_attachment.data.force_detach
    )
    error_message = "루트와 DB 볼륨의 크기, 암호화 및 분리 조건을 확인하세요."
  }

  assert {
    condition = (
      strcontains(aws_instance.server.user_data, "BindsTo=data.mount") &&
      strcontains(aws_instance.server.user_data, "ExecStartPre=/usr/local/sbin/baton-data check vol-0123456789abcdef0") &&
      strcontains(aws_instance.server.user_data, "/usr/local/sbin/baton-data init vol-0123456789abcdef0") &&
      length(base64encode(aws_instance.server.user_data)) <= 21844
    )
    error_message = "초기화 스크립트의 볼륨 검사와 EC2 사용자 데이터 크기 제한을 확인하세요."
  }
}

# SMTP 활성화는 발신 포트만 추가한다. 외부에서 들어오는 연결은 계속 차단한다.
run "smtp_enabled" {
  command = plan

  variables {
    enable_ses_smtp = true
  }

  assert {
    condition = (
      length(aws_security_group.server.ingress) == 0 &&
      toset([
        for rule in aws_security_group.server.egress : [rule.protocol, rule.from_port, rule.to_port]
      ]) == toset([["tcp", 80, 80], ["tcp", 443, 443], ["tcp", 587, 587]])
    )
    error_message = "SMTP를 켜면 수신은 차단하고 TCP 80·443·587 발신만 허용해야 합니다."
  }
}

run "runtime_permissions" {
  command = plan
  variables {
    allow_google_login_parameters = false
  }

  assert {
    condition = (
      toset(keys(aws_ecr_repository.app)) == toset(["frontend", "backend"]) &&
      alltrue([for repo in aws_ecr_repository.app : repo.image_tag_mutability == "IMMUTABLE" && !repo.force_delete]) &&
      alltrue([for rule in aws_ecr_lifecycle_policy.app : jsondecode(rule.policy).rules[0].selection.tagStatus == "untagged"])
    )
    error_message = "앱별 저장소를 분리하고 태그가 붙은 복귀 이미지를 보존하세요."
  }

  # 순서와 관계없이 각 Sid에 허용된 작업과 대상을 따로 대조한다.
  # IAM은 단일 작업과 리소스를 문자열로도 표현하므로 목록과 같은 집합으로 비교한다.
  assert {
    condition = alltrue([
      for statement in jsondecode(aws_iam_role_policy.server.policy).Statement : statement.Effect == "Allow"
    ])
    error_message = "EC2 실행 정책에는 허용할 권한만 명시해야 합니다."
  }

  assert {
    condition = (
      {
        for statement in jsondecode(aws_iam_role_policy.server.policy).Statement :
        statement.Sid => toset(flatten([statement.Action]))
      } ==
      {
        ManageViaSSM = toset([
          "ssm:UpdateInstanceInformation",
          "ssmmessages:CreateControlChannel", "ssmmessages:CreateDataChannel",
          "ssmmessages:OpenControlChannel", "ssmmessages:OpenDataChannel"
        ])
        AuthenticateToECR = toset(["ecr:GetAuthorizationToken"])
        PullAppImages = toset([
          "ecr:BatchCheckLayerAvailability", "ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer"
        ])
        ReadDatabaseCredentials = toset(["ssm:GetParameter", "ssm:GetParameters"])
        ReadJwtSigningKey       = toset(["ssm:GetParameter"])
        ReadSesSmtpCredentials  = toset(["ssm:GetParameter"])
      }
    )
    error_message = "SSM·ECR 작업을 확인하세요. 일괄 조회는 DB·Redis에만 허용하고 JWT·SMTP는 개별 조회만 허용합니다."
  }

  assert {
    condition = (
      {
        for statement in jsondecode(aws_iam_role_policy.server.policy).Statement :
        statement.Sid => toset(flatten([statement.Resource]))
      } ==
      {
        ManageViaSSM      = toset(["*"])
        AuthenticateToECR = toset(["*"])
        PullAppImages     = toset([for repo in aws_ecr_repository.app : repo.arn])
        ReadDatabaseCredentials = toset([
          for key in ["BATON_DB_PASSWORD", "BATON_POSTGRES_ADMIN_PASSWORD", "BATON_REDIS_PASSWORD"] :
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/${key}"
        ])
        ReadJwtSigningKey = toset([
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_JWT_PRIVATE_KEY"
        ])
        ReadSesSmtpCredentials = toset([
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_SES_USERNAME",
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_SES_PASSWORD"
        ])
      }
    )
    error_message = "EC2의 이미지 조회는 두 ECR 저장소로, 비밀값 조회는 DB·Redis 3개, JWT 1개, SMTP 2개의 지정된 경로로 제한해야 합니다."
  }
}

# 기본 정책은 위에서 확인한다. 승인 후에도 구글 두 경로의 개별 조회만 추가할 수 있다.
run "google_login_credentials" {
  command = plan
  variables {
    allow_google_login_parameters = true
  }
  assert {
    condition = (
      length(jsondecode(aws_iam_role_policy.server.policy).Statement) == 7 &&
      one([for statement in jsondecode(aws_iam_role_policy.server.policy).Statement :
        statement if statement.Sid == "ReadGoogleLoginCredentials"
        ]) == {
        Sid    = "ReadGoogleLoginCredentials"
        Effect = "Allow"
        Action = "ssm:GetParameter"
        Resource = [
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_GOOGLE_CLIENT_ID",
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_GOOGLE_CLIENT_SECRET"
        ]
      }
    )
    error_message = "구글 로그인을 위한 EC2 권한은 지정한 두 경로의 ssm:GetParameter만 허용합니다."
  }
}

# 구글이 꺼져 있어도 카카오에 필요한 두 값만 독립적으로 허용한다.
run "kakao_login_credentials" {
  command = plan
  variables {
    allow_kakao_login_parameters = true
  }
  assert {
    condition = (
      length(jsondecode(aws_iam_role_policy.server.policy).Statement) == 7 &&
      one([for statement in jsondecode(aws_iam_role_policy.server.policy).Statement :
        statement if statement.Sid == "ReadKakaoLoginCredentials"
        ]) == {
        Sid    = "ReadKakaoLoginCredentials"
        Effect = "Allow"
        Action = "ssm:GetParameter"
        Resource = [
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_KAKAO_CLIENT_ID",
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_KAKAO_CLIENT_SECRET"
        ]
      }
    )
    error_message = "카카오 로그인을 위한 EC2 권한은 지정한 두 경로의 ssm:GetParameter만 허용합니다."
  }
}

# 다른 제공자가 꺼져 있어도 네이버에 필요한 두 값만 독립적으로 허용한다.
run "naver_login_credentials" {
  command = plan
  variables {
    allow_naver_login_parameters = true
  }
  assert {
    condition = (
      length(jsondecode(aws_iam_role_policy.server.policy).Statement) == 7 &&
      one([for statement in jsondecode(aws_iam_role_policy.server.policy).Statement :
        statement if statement.Sid == "ReadNaverLoginCredentials"
        ]) == {
        Sid    = "ReadNaverLoginCredentials"
        Effect = "Allow"
        Action = "ssm:GetParameter"
        Resource = [
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_NAVER_CLIENT_ID",
          "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_NAVER_CLIENT_SECRET"
        ]
      }
    )
    error_message = "네이버 로그인을 위한 EC2 권한은 지정한 두 경로의 ssm:GetParameter만 허용합니다."
  }
}

# 동시에 켜도 각 제공자 단독 구성에서 승인한 세 정책만 추가된다.
run "all_social_login_credentials" {
  command = plan
  variables {
    allow_google_login_parameters = true
    allow_kakao_login_parameters  = true
    allow_naver_login_parameters  = true
  }
  assert {
    condition = (
      length(jsondecode(aws_iam_role_policy.server.policy).Statement) == 9 &&
      toset(flatten([for statement in jsondecode(aws_iam_role_policy.server.policy).Statement :
        statement.Resource if endswith(statement.Sid, "LoginCredentials") && statement.Action == "ssm:GetParameter"
        ])) == toset([
        for key in ["GOOGLE_CLIENT_ID", "GOOGLE_CLIENT_SECRET", "KAKAO_CLIENT_ID", "KAKAO_CLIENT_SECRET", "NAVER_CLIENT_ID", "NAVER_CLIENT_SECRET"] :
        "arn:aws:ssm:ap-northeast-2:123456789012:parameter/baton/prod/BATON_${key}"
      ])
    )
    error_message = "동시 활성화 시 소셜 로그인 권한은 구글·카카오·네이버 여섯 경로의 개별 조회로 한정합니다."
  }
}

run "reject_unpinned_image" {
  command = plan
  variables {
    ubuntu_ami_id = "latest"
  }
  expect_failures = [var.ubuntu_ami_id]
}

# 실계정이나 실제 OIDC 토큰 없이 앱별 신뢰 조건과 실행 대상을 검사한다.
run "release_deployments" {
  command = plan

  override_resource {
    override_during = plan
    target          = aws_iam_openid_connect_provider.github
    values          = { arn = "arn:aws:iam::123456789012:oidc-provider/token.actions.githubusercontent.com" }
  }

  override_resource {
    override_during = plan
    target          = aws_instance.server
    values          = { arn = "arn:aws:ec2:ap-northeast-2:123456789012:instance/i-0123456789abcdef0" }
  }

  override_resource {
    override_during = plan
    target          = aws_ssm_document.deploy["backend"]
    values          = { arn = "arn:aws:ssm:ap-northeast-2:123456789012:document/BatonDeploy-backend" }
  }

  override_resource {
    override_during = plan
    target          = aws_ssm_document.deploy["frontend"]
    values          = { arn = "arn:aws:ssm:ap-northeast-2:123456789012:document/BatonDeploy-frontend" }
  }

  assert {
    condition = alltrue([
      for app, id in { backend = "1442095702", frontend = "1442096183" } :
      jsondecode(aws_iam_role.deploy[app].assume_role_policy).Statement[0].Condition.StringEquals == {
        "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
        "token.actions.githubusercontent.com:sub" = "repo:baton-26@351170413/baton-${app}@${id}:ref:refs/heads/release"
      }
    ])
    error_message = "원본 저장소 ID와 release 브랜치를 모두 대조해야 합니다."
  }

  assert {
    condition = alltrue([
      for app, doc in aws_ssm_document.deploy :
      toset(keys(jsondecode(doc.content).parameters)) == toset(["CommitSha"]) &&
      jsondecode(doc.content).parameters.CommitSha.allowedPattern == "^[0-9a-f]{40}$" &&
      jsondecode(doc.content).parameters.CommitSha.interpolationType == "ENV_VAR" &&
      jsondecode(doc.content).mainSteps[0].inputs.runCommand[0] == "exec /opt/baton/current/scripts/deploy.sh ${app} \"$SSM_CommitSha\""
    ])
    error_message = "명령과 앱 이름을 고정하고 SHA만 환경변수로 전달해야 합니다."
  }

  assert {
    condition = alltrue([
      for app, policy in aws_iam_role_policy.deploy :
      length(jsondecode(policy.policy).Statement) == 4 &&
      jsondecode(policy.policy).Statement[1].Resource == aws_ecr_repository.app[app].arn &&
      toset(jsondecode(policy.policy).Statement[2].Resource) == toset([aws_instance.server.arn, aws_ssm_document.deploy[app].arn]) &&
      toset(flatten(jsondecode(policy.policy).Statement[*].Action)) == toset([
        "ecr:GetAuthorizationToken", "ecr:BatchCheckLayerAvailability", "ecr:InitiateLayerUpload",
        "ecr:UploadLayerPart", "ecr:CompleteLayerUpload", "ecr:PutImage", "ecr:BatchGetImage",
        "ssm:SendCommand", "ssm:GetCommandInvocation"
      ])
    ])
    error_message = "배포 역할은 자기 ECR, 전용 문서와 지정한 서버에만 배포해야 합니다."
  }

  # PR 주체만 지정하면 모든 PR이 일치한다. 보호된 워크플로와 PR 참조도 함께 고정한다.
  assert {
    condition = (
      length(jsondecode(aws_iam_role.backup_check.assume_role_policy).Statement) == 2 &&
      alltrue([for s in jsondecode(aws_iam_role.backup_check.assume_role_policy).Statement :
        s.Principal == { Federated = aws_iam_openid_connect_provider.github.arn } &&
        s.Action == "sts:AssumeRoleWithWebIdentity" && s.Effect == "Allow"
      ]) &&
      jsondecode(aws_iam_role.backup_check.assume_role_policy).Statement[0].Condition == {
        StringEquals = {
          "token.actions.githubusercontent.com:aud"              = "sts.amazonaws.com"
          "token.actions.githubusercontent.com:sub"              = "repo:baton-26@351170413/baton-backend@1442095702:pull_request"
          "token.actions.githubusercontent.com:job_workflow_ref" = "baton-26/baton-backend/.github/workflows/backup-health.yml@refs/heads/develop"
        }
        StringLike = { "token.actions.githubusercontent.com:ref" = "refs/pull/*/merge" }
      } &&
      jsondecode(aws_iam_role.backup_check.assume_role_policy).Statement[1].Condition == {
        StringEquals = {
          "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com"
          "token.actions.githubusercontent.com:sub" = "repo:baton-26@351170413/baton-backend@1442095702:ref:refs/heads/release"
        }
      }
    )
    error_message = "조회 역할은 원본의 승인된 PR 검사와 백엔드 release에만 허용합니다."
  }

  assert {
    condition = (
      aws_iam_role_policy.backup_check.role == "baton-prod-backup-check" &&
      jsondecode(aws_iam_role_policy.backup_check.policy).Statement == [{
        Effect    = "Allow"
        Action    = "cloudwatch:GetMetricData"
        Resource  = "*"
        Condition = { StringEquals = { "aws:RequestedRegion" = "ap-northeast-2" } }
      }]
    )
    error_message = "백업 확인에 서울 CloudWatch 지표 조회 이외의 권한을 부여하지 않습니다."
  }
}
