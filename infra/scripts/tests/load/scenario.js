// 가상 사용자마다 별도 세션으로 웹 화면과 보호된 조회 API를 번갈아 요청한다.
import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Counter, Gauge, Rate, Trend } from 'k6/metrics';

const smoke = __ENV.MODE === 'local';
const local = smoke || __ENV.MODE === 'local-full';
const port = Number(__ENV.PORT);
if (!(local && Number.isInteger(port) && port >= 1024 && port <= 65535) &&
    !(__ENV.MODE === 'ec2' && port === 18443)) {
    throw new Error('격리 시험 실행기에서만 호출하세요.');
}
const origin = 'https://load.baton.invalid';
const host = local ? '127.0.0.1' : '10.74.3.10';
const levels = smoke ? [2] : [10, 50, 100];
const ramp = smoke ? 1 : 10;
const steady = smoke ? 10 : 60;
const interval = steady + ramp;
const pages = ['home', 'guide', 'me', 'regions'];
const loginTime = new Trend('login_ms', true);
const startTime = new Gauge('start_ms');
const errors = new Rate('read_failed');

// 전체 및 경로별 통계에서 준비 시간과 증원 구간을 제외한다.
function metrics(n) {
    const routes = {};
    for (const page of pages) routes[page] = new Trend('ms_' + page + '_' + n, true);
    return {
        requests: new Counter('reads_' + n),
        failed: new Rate('failed_' + n),
        latency: new Trend('ms_' + n, true),
        routes,
    };
}

const groups = levels.map(metrics);
const thresholds = {
    read_failed: [{ threshold: 'rate<0.05', abortOnFail: true, delayAbortEval: '10s' }],
};
for (const n of levels) {
    thresholds['reads_' + n] = ['count>=' + (4 * n)];
    thresholds['failed_' + n] = ['rate<0.01'];
    thresholds['ms_' + n] = ['p(95)<1000'];
}

export const options = {
    hosts: { 'load.baton.invalid:443': host + ':' + port },
    // macOS에서는 시스템 키체인에 시험 CA를 설치하지 않는다. Linux 실행기는 임시 CA로 검증한다.
    insecureSkipTLSVerify: local,
    maxRedirects: 0,
    setupTimeout: '5m',
    summaryTrendStats: ['avg', 'p(95)', 'p(99)', 'count'],
    thresholds,
    scenarios: {
        browse: {
            executor: 'ramping-vus', startVUs: 0, gracefulRampDown: '0s',
            stages: levels.flatMap(target => [
                { duration: ramp + 's', target }, { duration: steady + 's', target },
            ]),
        },
    },
};

// 응답 형식 오류도 조회 실패에 포함하되 응답 내용은 출력하지 않는다.
function json(response) {
    try { return response.json() || {}; } catch { return {}; }
}

// 로그인 전용 구간이다. 같은 IP의 인증 요청 제한(분당 30회)을 유지한다.
export function setup() {
    const page = http.get(origin + '/', { timeout: '5s' });
    if (page.status !== 200 || !page.body.includes('local-https-verify-google-123456')) {
        throw new Error('시험 사이트 표식이 없습니다.');
    }
    const users = [];
    const ids = new Set();
    for (let i = 1; i <= levels[levels.length - 1]; i++) {
        if (i > 1) sleep(2.05);
        http.cookieJar().clear(origin + '/');
        const csrf = http.get(origin + '/api/v1/auth/csrf', { timeout: '5s' });
        const token = json(csrf).token;
        if (csrf.status !== 200 || !token) throw new Error('CSRF 준비 실패');
        const response = http.post(origin + '/api/v1/auth/login', JSON.stringify({
            email: 'load' + i + '@example.test', password: 'baton-local-only',
        }), { headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, timeout: '5s' });
        const { id, role } = json(response);
        const access = response.cookies['__Host-baton-access']?.[0]?.value;
        if (response.status !== 200 || !id || ids.has(id) || !access ||
            role !== (i % 2 ? 'OWNER' : 'INSTRUCTOR')) {
            throw new Error('시험 로그인 실패 HTTP ' + response.status);
        }
        loginTime.add(response.timings.duration);
        ids.add(id);
        users.push({ id, role, access });
    }
    return users;
}

// HTTP 200과 함께 계정 분리 및 본문을 확인한다.
function valid(page, response, user) {
    if (response.status !== 200) return false;
    if (page === 'me') {
        const data = json(response);
        return data.id === user.id && data.role === user.role;
    }
    if (page === 'regions') return json(response).items?.[0]?.level === 'SIDO';
    return response.body.includes('<html') && response.body.includes('바톤');
}

// 각 사용자는 한 요청 뒤 0.8~1.2초 쉬며, 단계별 요청 수를 초당 목표치로 고정하지 않는다.
export default function browse(users) {
    if (__ITER === 0) startTime.add(exec.scenario.startTime);
    const user = users[exec.vu.idInTest - 1];
    const page = pages[(__ITER + __VU) % pages.length];
    const path = {
        home: '/', guide: '/guide?role=' + user.role.toLowerCase(),
        me: '/api/v1/auth/me', regions: '/api/v1/regions',
    }[page];
    const elapsed = (Date.now() - exec.scenario.startTime) / 1000;
    const response = http.get(origin + path, {
        timeout: '5s', cookies: { '__Host-baton-access': user.access }, tags: { name: page },
    });
    const failed = !valid(page, response, user);
    errors.add(failed);
    const group = groups[Math.floor(elapsed / interval)];
    if (group && elapsed % interval >= ramp) {
        group.requests.add(1);
        group.failed.add(failed);
        group.latency.add(response.timings.duration);
        group.routes[page].add(response.timings.duration);
    }
    sleep(0.8 + Math.random() * 0.4);
}

// 쿠키와 응답 원문 없이 구간별 집계만 남긴다. 로그인과 증원 구간은 RPS에서 제외한다.
export function handleSummary(data) {
    const values = name => data.metrics[name]?.values ?? {};
    const stages = levels.map(n => ({
        vus: n, seconds: steady, reads: values('reads_' + n).count,
        errors: values('failed_' + n).passes, failureRate: values('failed_' + n).rate,
        latency: values('ms_' + n),
        p95: Object.fromEntries(pages.map(page => [page, values('ms_' + page + '_' + n)['p(95)']])),
    }));
    return { stdout: JSON.stringify({
        startMs: values('start_ms').value, ramp, login: values('login_ms'), stages,
    }) + '\n' };
}
