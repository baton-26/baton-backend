"""바톤 운영 설정을 읽기만 한다. 비밀값, 회원 정보와 리소스 주소는 출력하지 않는다."""
from datetime import datetime, timedelta, timezone
from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "load"))
from exercise import aws, require


def inspect_host():
    """운영 서버는 전환 전 비공개 상태를 기준으로 한다. SSM 명령을 실행하지 않는다."""
    reply = aws("ec2", "describe-instances", "--filters", "Name=tag:Name,Values=baton-prod",
                "Name=instance-state-name,Values=running")
    server, = [s for r in reply["Reservations"] for s in r["Instances"]]
    instance = server["InstanceId"]
    metadata = server["MetadataOptions"]
    require(not server.get("KeyName") and metadata["HttpTokens"] == "required"
            and metadata["HttpPutResponseHopLimit"] == 1, "SSH key or metadata settings")
    ids = [g["GroupId"] for g in server["SecurityGroups"]]
    groups = aws("ec2", "describe-security-groups", "--group-ids", *ids)["SecurityGroups"]
    require(len(groups) == len(ids) and not any(g["IpPermissions"] for g in groups), "inbound rules")
    ports = set()
    for group in groups:
        for rule in group["IpPermissionsEgress"]:
            require(rule["IpProtocol"] == "tcp" and rule["FromPort"] == rule["ToPort"], "egress range")
            ports.add(rule["FromPort"])
    require(ports in ({80, 443}, {80, 443, 587}), "unexpected outbound ports")
    print("IMDSv2 hop=1 SSH-key=none ingress=0 egress", sorted(ports))
    devices = {d["Ebs"]["VolumeId"]: d["Ebs"]["DeleteOnTermination"] for d in server["BlockDeviceMappings"]}
    volumes = aws("ec2", "describe-volumes", "--volume-ids", *devices)["Volumes"]
    require(len(volumes) == 2 and all(v["Encrypted"] and v["VolumeType"] == "gp3" for v in volumes)
            and sorted((v["Size"], devices[v["VolumeId"]]) for v in volumes) == [(20, True), (30, False)],
            "volume settings")
    print("EBS gp3 encrypted root=20 data=30 data retained")
    return instance


def inspect_identity(account, instance):
    """사용자와 루트의 키 사용 여부, 각 원본 저장소의 배포 범위를 확인한다."""
    summary = aws("iam", "get-account-summary")["SummaryMap"]
    require(summary["AccountMFAEnabled"] == 1 and not summary["AccountAccessKeysPresent"], "root settings")
    require(aws("iam", "list-mfa-devices", "--user-name", "ychoik")["MFADevices"]
            and not aws("iam", "list-access-keys", "--user-name", "ychoik")["AccessKeyMetadata"], "operator")
    print("root and operator MFA, no access keys")
    for app, repo in (("backend", "baton-backend@1442095702"), ("frontend", "baton-frontend@1442096183")):
        role = "baton-prod-deploy-" + app
        trust = aws("iam", "get-role", "--role-name", role)["Role"]["AssumeRolePolicyDocument"]
        rule, = trust["Statement"]
        issuer = "token.actions.githubusercontent.com"
        require(rule["Effect"] == "Allow" and rule["Action"] == "sts:AssumeRoleWithWebIdentity"
                and rule["Principal"] == {"Federated": f"arn:aws:iam::{account}:oidc-provider/{issuer}"}
                and rule["Condition"]["StringEquals"] == {
                    issuer + ":aud": "sts.amazonaws.com",
                    issuer + ":sub": f"repo:baton-26@351170413/{repo}:ref:refs/heads/release"
                }, "OIDC trust " + app)
        policy = aws("iam", "get-role-policy", "--role-name", role, "--policy-name", "baton-release-" + app)
        statements = policy["PolicyDocument"]["Statement"]
        send, = [item for item in statements if "ssm:SendCommand" in item["Action"]]
        require(set(send["Resource"]) == {f"arn:aws:ec2:ap-northeast-2:{account}:instance/{instance}",
                                          f"arn:aws:ssm:ap-northeast-2:{account}:document/BatonDeploy-{app}"},
                "SSM scope " + app)
        print(app, "release OIDC and explicit deploy document")


def inspect_storage(account):
    """버킷 설정과 이미지 정책만 확인한다. 백업 객체와 파라미터 값은 조회하지 않는다."""
    for kind, bucket in (("state", f"baton-tfstate-{account}-ap-northeast-2"),
                         ("backup", f"baton-prod-postgres-{account}-apne2")):
        args = ["--bucket", bucket, "--expected-bucket-owner", account]
        block = aws("s3api", "get-public-access-block", *args)["PublicAccessBlockConfiguration"]
        require(len(block) == 4 and all(block.values()), kind + " public settings")
        require(aws("s3api", "get-bucket-versioning", *args)["Status"] == "Enabled", kind + " versioning")
        rule, = aws("s3api", "get-bucket-encryption", *args)["ServerSideEncryptionConfiguration"]["Rules"]
        print(kind, "public block 4/4 versioning", rule["ApplyServerSideEncryptionByDefault"]["SSEAlgorithm"])
        if kind == "backup":
            require(not aws("s3api", "get-bucket-policy-status", *args)["PolicyStatus"]["IsPublic"], "public")
            rules = aws("s3api", "get-bucket-lifecycle-configuration", *args)["Rules"]
            days = {r["ID"]: r["Expiration"]["Days"] for r in rules if r["ID"].startswith("expire-")
                    and r["Status"] == "Enabled"}
            require(days == {"expire-base": 7, "expire-wal": 9, "expire-dump": 7}, "retention")
            print("dump=7 base=7 wal=9")
    repos = aws("ecr", "describe-repositories", "--repository-names", "baton-backend", "baton-frontend")
    require(len(repos["repositories"]) == 2 and all(r["imageTagMutability"] == "IMMUTABLE"
            and r["imageScanningConfiguration"]["scanOnPush"] for r in repos["repositories"]), "ECR config")
    print("ECR immutable and scan on push x2")
    params = aws("ssm", "describe-parameters", "--parameter-filters",
                 "Key=Name,Option=BeginsWith,Values=/baton/prod/")["Parameters"]
    required = {"POSTGRES_ADMIN_PASSWORD", "DB_PASSWORD", "REDIS_PASSWORD",
                "JWT_PRIVATE_KEY", "SES_USERNAME", "SES_PASSWORD"}
    protected = {p["Name"] for p in params if p["Type"] == "SecureString"}
    require({"/baton/prod/BATON_" + key for key in required} <= protected, "runtime secrets")
    print("SSM required secrets SecureString", len(required))


def inspect_monitoring(instance):
    """알람 설정과 최근 10분의 실제 데이터 수신 여부를 따로 확인한다."""
    alarms = aws("cloudwatch", "describe-alarms", "--alarm-name-prefix", "baton-prod-ops-")["MetricAlarms"]
    print("alarms", len(alarms), "OK", sum(a["StateValue"] == "OK" for a in alarms),
          "enabled", sum(a["ActionsEnabled"] for a in alarms))
    end = datetime.now(timezone.utc)
    for metric in ("CollectorHealthy", "WebHealthy", "ApiHealthy", "BackupHealthy", "WalHealthy", "TlsDays"):
        data = aws("cloudwatch", "get-metric-statistics", "--metric-name", metric, "--namespace",
                   "Baton/Production", "--dimensions", "Name=InstanceId,Value=" + instance, "--period", "60",
                   "--start-time", (end-timedelta(minutes=10)).isoformat(), "--end-time", end.isoformat(),
                   "--statistics", "Minimum")["Datapoints"]
        require(data, "no sample " + metric)
        value = max(data, key=lambda p: p["Timestamp"])["Minimum"]
        print(metric, value)
        require(value >= (14 if metric == "TlsDays" else 1), "latest sample " + metric)
    # 전달 실패를 같은 문자 경로로 재통지하지 않는 세 경보는 콘솔에서만 확인한다.
    silent = {"baton-prod-ops-Delivery" + k for k in ("Function", "Events", "Sms")}
    require(len(alarms) == 22 and all(a["StateValue"] == "OK" for a in alarms)
            and {a["AlarmName"] for a in alarms if not a["ActionsEnabled"]} == silent, "check alarms")


if __name__ == "__main__":
    caller = aws("sts", "get-caller-identity")
    require(re.fullmatch(r"arn:aws:iam::[0-9]{12}:user/ychoik", caller["Arn"]), "operator required")
    host = inspect_host()
    inspect_identity(caller["Account"], host)
    inspect_storage(caller["Account"])
    inspect_monitoring(host)
