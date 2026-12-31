#!/bin/bash
# check-https.sh가 만든 고유 프로젝트에서만 배포한다. 운영 명령의 main은 호출하지 않는다.
source infra/scripts/tests/bluegreen.sh
source infra/scripts/tests/load/target.sh

# 실제 실행 파일과 같은 버전 라벨을 가진 두 이미지를 격리 전용 이름으로만 참조한다.
stage_image() {
    local kind=$1 image=$2 sha tag
    sha=$(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image")
    [[ $sha =~ ^[a-f0-9]{40}$ ]] || { echo "이미지의 커밋 라벨이 필요합니다." >&2; return 1; }
    tag="$registry/baton-$kind:$sha"
    docker tag "$image" "$tag"
    slot_images+=("$tag")
    staged_sha=$sha
}

# 설정을 복사해 임시 도메인과 시험 고정값만 적용한다. 실제 배포 파일과 호스트 설정은 바꾸지 않는다.
prepare_comparison() {
    [[ $root =~ ^/(tmp|data)/baton-https[.][a-zA-Z0-9]{8}$ && $app_project =~ ^baton-tls-[a-f0-9]{12}$ ]]
    environment=${3#--compare-} method=$4 service=$5 outcome=$7 members=$8
    state=$home/state registry=$app_project.invalid
    export BATON_GOOGLE_ENABLED=false BATON_NAVER_ENABLED=false BATON_KAKAO_ENABLED=false
    export BATON_NOTIFICATION_EMAIL_ENABLED=false BATON_NOTIFICATION_EMAIL_SINCE=""
    unset BATON_{GOOGLE,NAVER,KAKAO}_CLIENT_{ID,SECRET}
    touch "$home/enable-signup"
    stage_image backend "$1"
    backend_sha=$staged_sha
    stage_image frontend "$2"
    frontend_sha=$staged_sha
    stage_image "$service" "$6"
    candidate_sha=$staged_sha
    previous_sha=$backend_sha
    if [[ $service == frontend ]]; then previous_sha=$frontend_sha; fi
    [[ $candidate_sha != "$previous_sha" ]] || { echo '서로 다른 이미지가 필요합니다.' >&2; return 1; }
    record_success "$state/backend" "$backend_sha" -
    record_success "$state/frontend" "$frontend_sha" -
    export BATON_BACKEND_IMAGE=$registry/baton-backend:$backend_sha
    export BATON_FRONTEND_IMAGE=$registry/baton-frontend:$frontend_sha

    local src=$bundle file
    bundle=$root/infra
    mkdir -p "$bundle"/{docker,nginx,scripts/{bluegreen,https,migrations}}
    cp "$src"/docker/{init-local.sql,compose.data.yml} "$bundle/docker/"
    cp "$src/nginx/nginx.conf" "$bundle/nginx/"
    cp "$src"/scripts/https/{probe.sh,public.yml,search.yml} "$bundle/scripts/https/"
    sed '/SPRING_DATASOURCE_PASSWORD:/a\
      BATON_MATCHING_DELAY: PT2H
' "$src/docker/compose.app.yml" > "$bundle/docker/compose.app.yml"
    sed -e 's/server_name www.baton26.kr;/server_name www.baton26.kr load.baton.invalid;/' \
        -e '/"8443:www.baton26.kr" 1;/a\
        "8443:load.baton.invalid" 1;
' "$src/scripts/https/nginx.conf" > "$bundle/scripts/https/nginx.conf"
    if [[ $environment == ec2 ]]; then
        [[ $base == /data && -f /run/baton-load-target ]]
        sed '/^    ports:$/a\
      - "10.74.3.10:18443:8443"
' "$src/scripts/https/compose.yml" > "$bundle/scripts/https/compose.yml"
    else
        cp "$src/scripts/https/compose.yml" "$bundle/scripts/https/"
    fi
    # 호스트의 임시 경로는 0700으로 유지하되 nginx 사용자가 설정 자체는 읽을 수 있게 한다.
    chmod 644 "$bundle/scripts/https/nginx.conf" "$bundle/nginx/nginx.conf" "$bundle/docker/init-local.sql"
    if [[ $method == legacy ]]; then
        local pinned=30e3bd97caa4eba3f771c432ec74ddf96055e39a
        for file in deploy.sh runtime.sh migrations/verify.py; do
            if [[ $environment == local ]]; then
                git show "$pinned:infra/scripts/$file" > "$bundle/scripts/$file"
            else
                cp "baseline/$pinned/$file" "$bundle/scripts/$file"
            fi
        done
    else
        cp "$src"/scripts/{deploy,runtime}.sh "$bundle/scripts/"
        cp "$src"/scripts/bluegreen/{compose.yml,jobs.yml,bridge.sh,rollout.sh,routes.py} "$bundle/scripts/bluegreen/"
        cp "$src/scripts/migrations/verify.py" "$bundle/scripts/migrations/"
    fi
    source "$bundle/scripts/runtime.sh"
    source "$bundle/scripts/deploy.sh"
    # 두 방식 모두 이미지를 미리 받는다. 배포 중 외부 다운로드와 임의의 이미지 선택을 막는다.
    fetch_image() {
        [[ $1 == "$registry/baton-"* ]] && docker image inspect "$1" >/dev/null
    }
    lock_deployment 5
    if [[ $method == bluegreen ]]; then route_state jobs; fi
}

# 두 서버에서 비교할 수 있도록 UTC 기준 밀리초를 남긴다.
now_ms() {
    python3 -c 'import time; print(time.time_ns() // 1000000)'
}

# 후보 전환 후 검사만 고의로 실패시킨다. 기존 버전으로 돌아간 뒤의 검사는 원래대로 실행한다.
inject_failure() {
    probe_deployment() {
        local image=$BATON_BACKEND_IMAGE
        if [[ $1 == frontend ]]; then image=$BATON_FRONTEND_IMAGE; fi
        if [[ $image == *":$candidate_sha" ]]; then
            if [[ ! -f $root/injected ]]; then now_ms > "$root/injected"; fi
            return 1
        fi
        probe "$1" && bash "$bundle/scripts/https/probe.sh" "$1" "$state/google-site-verification"
    }
}

# 셸 반환값 외에 실제 정상 버전과 데이터 컨테이너, 기존 세션을 확인한다.
deploy_once() {
    local code=0 expected=$candidate_sha start end rollback=null
    if [[ $outcome == rollback ]]; then inject_failure; fi
    start=$(now_ms)
    rollout "$service" "$candidate_sha" > "$root/rollout" || code=$?
    end=$(now_ms)
    if [[ $outcome == rollback ]]; then
        [[ $code != 0 && -s $root/injected ]]
        expected=$previous_sha
        rollback=$((end - $(cat "$root/injected")))
    else
        [[ $code == 0 ]]
    fi
    if [[ $method == bluegreen ]]; then
        route_state ready
        jq -e --arg app "$service" --arg sha "$expected" '.active[$app].sha == $sha' "$state/bluegreen.json" >/dev/null
    else
        [[ $(awk '{ print $1 }' "$state/$service") == "$expected" ]]
        verify_image "$service" "$registry/baton-$service:$expected"
    fi
    [[ $(data ps -q | sort) == "$data_ids" && $(app ps -q nginx) == "$router" ]]
    check_accounts
    jq -n --arg environment "$environment" --arg method "$method" --arg service "$service" \
        --arg outcome "$outcome" --argjson start "$start" --argjson end "$end" --argjson rollback "$rollback" \
        --argjson images "$images" '{environment:$environment,method:$method,service:$service,outcome:$outcome,
        startMs:$start,endMs:$end,deployMs:($end-$start),rollbackMs:$rollback,images:$images}' > "$root/timing"
}

# 같은 초기 상태에서 한 회만 측정한다. 최초 프록시와 프론트 이전 시간은 반복 교체에서 제외한다.
run_comparison() {
    local load=infra/scripts/tests/load router images
    seed_load_members "$members"
    if [[ $method == bluegreen ]]; then
        install_proxy
        rollout frontend "$frontend_sha" > "$root/initial"
        if [[ $service == backend ]]; then rollout backend "$backend_sha" >> "$root/initial"; fi
    fi
    router=$(app ps -q nginx)
    images=$(docker image inspect --format '{{.Id}}' "${slot_images[@]}" | jq -Rsc 'split("\n")[:-1]')
    check_accounts
    if [[ $environment == local ]]; then
        bash "$load/measure.sh" local "$BATON_TLS_PORT" "$members" "$outcome" "$root/measure" &
        measurement_pid=$!
        # 웹과 API 모두 5초 이상 관측한 뒤에만 실제 전환을 시작한다.
        until [[ -s $root/measure/events ]] && [[ $(grep -c '"probe","me"' "$root/measure/events") -ge 21 ]]; do
            kill -0 "$measurement_pid" || { wait "$measurement_pid"; return 1; }
            sleep 0.2
        done
        deploy_once
        wait "$measurement_pid"
        measurement_pid=
        python3 -B "$load/results.py" join "$root/measure/report" "$root/timing"
    else
        timedatectl show -p NTPSynchronized --value | grep -qx yes
        echo "$pg_id" > /run/baton-load-db
        install -m 0644 "$root/ca.crt" /run/baton-load-ca.crt
        timeout 420 bash -c 'until test -f /run/baton-load-switch; do sleep 0.2; done'
        deploy_once
        mv "$root/timing" /run/baton-load-timing
        timeout 360 bash -c 'until test -f /run/baton-load-done; do sleep 1; done'
    fi
    check_accounts
}
