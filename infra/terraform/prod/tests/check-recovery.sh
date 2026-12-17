#!/bin/bash
# AWS CLI와 Terraform을 실행하지 않고 로컬 사전 검사의 경계를 확인한다.
set -euo pipefail
cd "$(dirname "$0")/.."
# shellcheck source=../recover-volume.sh
source ./recover-volume.sh

account=123456789012
instance=i-0123456789abcdef0
volume=vol-0123456789abcdef0
plan=$(jq -n --arg account "$account" '{
    timestamp: ((now - 120) | todateiso8601),
    variables: {aws_account_id: {value: $account}},
    resource_changes: (["aws_instance.server","aws_ebs_volume.data","aws_volume_attachment.data"]
        | map({address: ., change: {actions: ["create"], before: null}}))
}')
planned=$(verify_plan "$account" <<<"$plan")
metadata=$(jq -n --arg instance "$instance" --arg volume "$volume" '{Volumes: [{
    VolumeId: $volume, State: "in-use", SnapshotId: "", Encrypted: true, Size: 30,
    VolumeType: "gp3", AvailabilityZone: "ap-northeast-2a", MultiAttachEnabled: false,
    CreateTime: ((now - 60) | todateiso8601 | sub("Z$"; ".598000+00:00")),
    Tags: ({Name:"baton-prod-data", Project:"baton", Environment:"prod", ManagedBy:"Terraform"}
        | to_entries | map({Key:.key, Value:.value})),
    Attachments: [{InstanceId: $instance, VolumeId: $volume, Device: "/dev/sdf",
        State: "attached", DeleteOnTermination: false, AttachTime: ((now - 30) | todateiso8601)}]
}]}')
verify_attachment "$instance" "$volume" "$planned" <<<"$metadata"

# 정상 응답에서 한 조건씩 변경해 위험한 입력이 통과하지 않는지 확인한다.
for change in '.variables.aws_account_id.value="000000000000"' \
    '.resource_changes[1].change.actions=["delete","create"]' \
    '.resource_changes[1].change.importing={id:"old"}' 'del(.resource_changes[2])'; do
    if jq "$change" <<<"$plan" | verify_plan "$account" >/dev/null; then
        echo "허용된 잘못된 계획 $change" >&2
        exit 1
    fi
done
for change in '.VolumeId="other"' '.SnapshotId="snap-test"' '.Size=20' '.Encrypted=false' \
    '.Tags=[]' '.Attachments[0].InstanceId="other"' '.Attachments[0].Device="/dev/sda1"' \
    '.Attachments += .Attachments' '.Attachments[0].DeleteOnTermination=true' \
    '.CreateTime=((now-300)|todateiso8601)' '.CreateTime=((now+60)|todateiso8601)'; do
    if jq ".Volumes[0] |= ($change)" <<<"$metadata" | verify_attachment "$instance" "$volume" "$planned"; then
        echo "허용된 잘못된 EBS 정보 $change" >&2
        exit 1
    fi
done

# 합성한 사용자 데이터와 실제 템플릿의 치환 결과를 독립적으로 대조한다.
rendered=$(jq -nrj --rawfile tpl init.sh.tftpl --rawfile mount mount-data.sh --arg id "$volume" \
    '$tpl | split("${mount_script}") | join($mount) | split("${data_volume_id}") | join($id)' |
    shasum -a 256 | cut -d" " -f1)
[[ "$(bootstrap_hash "$volume")" == "$rendered" ]]
if verify_attachment "$instance" "$volume" "$((planned - 3600))" <<<"$metadata"; then
    echo "오래된 계획이 허용됐습니다." >&2
    exit 1
fi

# 명령 생성까지 모의 실행한다. 외부 접속과 실제 SSM 실행은 모두 대역으로 차단한다.
aws() {
    case "$1 $2" in
        'sts get-caller-identity') echo 123456789012 ;;
        'ec2 describe-volumes') echo "$metadata" ;;
        *) return 1 ;;
    esac
}

# 모의 최초 계획 및 Terraform 출력값만 반환한다.
terraform() {
    case "$1" in
        show) echo "$plan" ;;
        output) echo '{"instance_id":{"value":"i-0123456789abcdef0"},"data_volume_id":{"value":"vol-0123456789abcdef0"}}' ;;
        *) return 1 ;;
    esac
}

# SSM에 전송될 본문을 실행하지 않고 Bash 구문과 인자만 확인한다.
send_once() {
    jq -er '.commands[0]' <<<"$2" | bash -n
    jq -er '.commands[0] | split("\n")[1]' <<<"$2"
}

boot_id=10000000-0000-4000-8000-000000000000
[[ "$(main check)" == "set -- check $instance $volume - $rendered" ]]
[[ "$(main initialize "$volume" "$boot_id")" == "set -- initialize $instance $volume $boot_id $rendered" ]]
if (main initialize vol-00000000000000000 "$boot_id") || (main initialize "$volume" invalid); then
    echo "잘못된 승인 정보가 허용됐습니다." >&2
    exit 1
fi
echo "생성 계획, 연결 대상, 사용자 데이터, SSM 인자 검사 통과"
