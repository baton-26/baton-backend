#!/bin/bash
# deploy.sh가 공통 잠금을 잡고 배포 설정을 한 번 읽은 뒤에만 호출한다.
source "$bundle/scripts/bluegreen/bridge.sh"

# 기존 Nginx나 다른 슬롯의 성공 응답이 후보 검사에 섞이지 않도록 내부 루프백만 사용한다.
probe_backend() {
    local id=$1 base=http://127.0.0.1:8080 response
    docker exec "$id" curl -fsS --max-time 4 "$base/actuator/health" |
        jq -e '.status == "UP"' >/dev/null || return 1
    response=$(docker exec "$id" curl -sS --max-time 4 -w '\n%{http_code}' "$base/api/v1/auth/me") || return 1
    [[ ${response##*$'\n'} == 401 ]] || return 1
    jq -e '.code == "AUTH_LOGIN_REQUIRED" and .instance == "/api/v1/auth/me"' \
        <<<"${response%$'\n'*}" >/dev/null || return 1
    probe_signup "$BATON_SIGNUP_ENABLED" "$id"
}

# 외부 연결 없이 후보의 실제 HTML과 같은 버전의 JS·CSS를 각각 하나 이상 확인한다.
probe_frontend() {
    verify_setting "$1" BATON_BOARD_API_ORIGIN http://nginx:8084 || return 1
    docker exec -i "$1" node --input-type=module - "$2" <<'JS'
const origin = "http://127.0.0.1:3000";
const sha = process.argv[2];
const options = { redirect: "error", signal: AbortSignal.timeout(8000) };
const page = await fetch(origin, options);
const html = await page.text();
if (!page.ok || !html.includes(`data-dpl-id="${sha}"`)) process.exit(1);
const files = [...html.matchAll(/(?:href|src)="(\/_next\/static\/[^"]+)"/g)];
for (const extension of ["js", "css"]) {
    const path = files.find(([, url]) => url.endsWith(`.${extension}?dpl=${sha}`))?.[1];
    if (!path) process.exit(1);
    const response = await fetch(origin + path, options);
    if (!response.ok || !(await response.arrayBuffer()).byteLength) process.exit(1);
}
JS
}

# 이전 컨테이너가 없는 슬롯만 새로 만든다. 검증이 끝나기 전에는 Nginx 경로를 건드리지 않는다.
start_candidate() {
    local service=$1 sha=$2 image=$3 id
    slot_app up -d --no-deps --no-recreate --pull never --wait --wait-timeout 120 "$service" || return 1
    id=$(slot_app --profile slots ps -q "$service") || return 1
    [[ "$id" =~ ^[a-f0-9]{64}$ ]] || return 1
    verify_container "${service%%-*}" "$image" "$id" || return 1
    docker inspect --format '{{json .NetworkSettings.Ports}}' "$id" |
        jq -e '[.[][]?] == []' >/dev/null || return 1
    if [[ $service == frontend-* ]]; then
        probe_frontend "$id" "$sha"
        return $?
    fi
    verify_setting "$id" BATON_SCHEDULER_SLOT "$service" || return 1
    probe_backend "$id" || return 1
    verify_migrations "$sha" "$service"
}

# 전환 기록을 만들기 전의 후보만 정리한다. 기록을 만든 뒤에는 상태 도구가 ID와 요청 종료를 확인한다.
discard_candidate() {
    local service=$1 id
    id=$(slot_app --profile slots ps --all -q "$service") || return 1
    [[ -n "$id" ]] || return 0
    [[ "$id" =~ ^[a-f0-9]{64}$ ]] || return 1
    [[ $(docker inspect --format '{{.Config.Image}}' "$id") == "$2" ]] || return 1
    docker stop --timeout -1 "$id" >/dev/null || return 1
    docker rm "$id" >/dev/null
}

# 한 앱만 이동한다. 프론트에서는 DB·메일·소셜 키를 조회하거나 마이그레이션을 실행하지 않는다.
rollout_slot() {
    local kind=$1 sha=$2 image="$registry/baton-$1:$2" pair active candidate phase
    if [[ $kind == frontend ]]; then
        # 가져오지 못한 이미지나 다른 커밋 때문에 이전 화면의 호환 슬롯을 먼저 비우지 않는다.
        export BATON_FRONTEND_IMAGE=$image
        fetch_image "$image" || return 1
        [[ $(docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$image") == "$sha" ]] || return 1
    fi
    pair=$(route_state "$kind") || return 1
    read -r active candidate <<<"$pair"
    [[ $active =~ ^${kind}(-blue|-green)?$ && $candidate =~ ^${kind}-(blue|green)$ && $active != "$candidate" ]] || return 1
    if [[ $kind == backend ]]; then
        export BATON_BACKEND_IMAGE=$image
        fetch_image "$image" || return 1
        python3 -I -B "$bundle/scripts/migrations/verify.py" --preflight \
            "$app_project" "$active" "$data_project" "$image" || return 1
    fi
    if ! start_candidate "$candidate" "$sha" "$image"; then
        discard_candidate "$candidate" "$image" || echo '후보 정리 상태를 확인하세요.' >&2
        echo '후보 검사 실패. 기존 요청 경로를 유지합니다.' >&2
        return 1
    fi
    if ! route_state stage "$candidate" "$sha"; then
        # 상태 기록 저장 중에 중단됐다면 임의로 후보를 지우지 않는다.
        if route_state ready; then
            discard_candidate "$candidate" "$image" || echo '후보 정리 상태를 확인하세요.' >&2
        fi
        return 1
    fi
    if route_state switch && probe_deployment "$kind" && route_state confirm; then
        # 확정 후의 정리 오류는 검증한 새 경로에서 정리만 재개한다.
        phase=$(route_state status) || return 1
        if [[ $phase == draining ]]; then
            route_state cleanup || { echo '정리 미완료. bridge.sh recover로 재확인하세요.' >&2; return 1; }
        else
            [[ $kind == frontend && $phase == ready ]] || return 1
        fi
        echo "$kind 배포 검증 성공 $sha ($candidate)"
        return 0
    fi
    echo "$kind 전환 실패. 마지막 정상 경로로 복구를 시도합니다." >&2
    recover_proxy || echo '복구 또는 정리 미완료. 두 버전과 정기 작업 담당을 확인하세요.' >&2
    return 1
}
