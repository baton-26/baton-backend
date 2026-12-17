#!/bin/bash
# 운영자 로컬에서 실행한다. 첫 적용 당시 저장한 prod/review.tfplan과 현재 상태가 모두 필요하다.
set -euo pipefail
export AWS_PAGER="" AWS_REGION=ap-northeast-2 AWS_DEFAULT_REGION=ap-northeast-2
export AWS_IGNORE_CONFIGURED_ENDPOINT_URLS=true

# 최초 생성 계획만 허용한다. 교체·가져오기·기존 디스크 재연결은 복구 대상이 아니다.
verify_plan() {
    jq -er --arg account "$1" '
        select(.variables.aws_account_id.value == $account)
        | [.resource_changes[] | select(.change.actions == ["create"] and
             .change.before == null and .change.importing == null) | .address] as $created
        | select((["aws_ebs_volume.data","aws_instance.server","aws_volume_attachment.data"] - $created) == [])
        | .timestamp | fromdateiso8601'
}

# 승인된 생성 건을 좁히기 위해 최초 계획과 생성 시각이 모두 최근 한 시간인 볼륨만 받는다.
verify_attachment() {
    jq -e --arg instance "$1" --arg volume "$2" --argjson planned "$3" '
        def epoch: sub("(\\.[0-9]+)?(\\+00:00|Z)$";"Z") | fromdateiso8601;
        (.Volumes | length == 1) and (.Volumes[0] |
            (.CreateTime | epoch) as $created |
            .VolumeId == $volume and .State == "in-use" and .SnapshotId == "" and
            .Encrypted == true and .Size == 30 and .VolumeType == "gp3" and
            .AvailabilityZone == "ap-northeast-2a" and .MultiAttachEnabled == false and
            (.Tags | from_entries | .Name == "baton-prod-data" and .Project == "baton"
                and .Environment == "prod" and .ManagedBy == "Terraform") and
            now - $planned < 3600 and $created >= $planned and $created <= now and
            (.Attachments | length == 1) and (.Attachments[0] |
                .InstanceId == $instance and .VolumeId == $volume and .Device == "/dev/sdf" and
                .State == "attached" and .DeleteOnTermination == false and
                (.AttachTime | epoch) >= $created and (.AttachTime | epoch) <= now))' >/dev/null
}

# 현재 체크아웃의 부팅 스크립트와 서버에 전달된 스크립트가 다르면 실행하지 않는다.
bootstrap_hash() {
    awk -v id="$1" '
        $0 == "${mount_script}" {
            while ((getline line < "mount-data.sh") > 0) print line
            print ""
            next
        }
        { gsub(/\$\{data_volume_id\}/, id); print }
    ' init.sh.tftpl | shasum -a 256 | cut -d" " -f1
}

# SSM 명령은 한 번만 전송한다. 응답 시간 초과는 재전송하지 않고 기존 명령 ID로 확인한다.
send_once() {
    local instance=$1 parameters=$2 id
    id=$(aws ssm send-command --instance-ids "$instance" --document-name AWS-RunShellScript \
        --parameters "$parameters" --timeout-seconds 60 --query Command.CommandId --output text)
    printf 'SSM command ID %s\n' "$id"
    aws ssm wait command-executed --command-id "$id" --instance-id "$instance" || true
    aws ssm get-command-invocation --command-id "$id" --instance-id "$instance" --output json |
        jq -er '.StandardOutputContent, .StandardErrorContent, .Status, (.Status == "Success")'
}

# check는 디스크를 읽기만 한다. initialize는 직전 검사에서 확인한 두 식별자를 다시 요구한다.
main() {
    cd "$(dirname "${BASH_SOURCE[0]}")"
    local account planned outputs instance volume boot=- digest params
    [[ $# == 1 && $1 == check || $# == 3 && $1 == initialize ]] || {
        echo '사용법: bash recover-volume.sh check | initialize <volume-id> <boot-id>' >&2
        exit 2
    }
    account=$(aws sts get-caller-identity --query Account --output text)
    [[ "$account" =~ ^[0-9]{12}$ ]]
    planned=$(terraform show -json review.tfplan | verify_plan "$account") || {
        echo "같은 계정의 최초 생성 계획을 확인하세요." >&2
        exit 1
    }
    outputs=$(terraform output -json)
    instance=$(jq -er '.instance_id.value' <<<"$outputs")
    volume=$(jq -er '.data_volume_id.value' <<<"$outputs")
    [[ "$instance" =~ ^i-[0-9a-f]{17}$ && "$volume" =~ ^vol-[0-9a-f]{17}$ ]]
    if [[ $1 == initialize ]]; then
        [[ $2 == "$volume" && $3 =~ ^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$ ]] || exit 2
        boot=$3
    fi
    aws ec2 describe-volumes --volume-ids "$volume" --output json |
        verify_attachment "$instance" "$volume" "$planned" || {
        echo "신규 볼륨의 생성 시각, 출처 또는 연결 정보를 확인할 수 없습니다." >&2
        exit 1
    }
    digest=$(bootstrap_hash "$volume")
    [[ "$digest" =~ ^[a-f0-9]{64}$ ]]
    params=$(jq -cn --rawfile body prepare-new-disk.sh --arg args "$1 $instance $volume $boot $digest" \
        '{commands:["#!/bin/bash\nset -- " + $args + "\n" + $body],executionTimeout:["900"]}')
    send_once "$instance" "$params"
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    main "$@"
fi
