// 가상 사용자마다 별도 세션으로 웹 화면과 보호된 조회 API를 번갈아 요청한다.
import http from 'k6/http';
import { login, pagesFor, valid } from './members.js';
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
const steady = smoke ? 16 : 60;
const interval = steady + ramp;
const pages = ['home', 'me', 'regions', 'jobs', 'profile', 'recommendations', 'match', 'interviews', 'schedule'];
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
    thresholds['reads_' + n] = ['count>=' + (8 * n)];
    for (const page of pages) thresholds['ms_' + page + '_' + n] = ['min>0', 'p(95)<1000'];
    thresholds['failed_' + n] = ['rate<0.01'];
    thresholds['ms_' + n] = [
        'p(95)<1000',
        { threshold: 'p(95)<3000', abortOnFail: true, delayAbortEval: '15s' },
    ];
}

export const options = {
    hosts: { 'load.baton.invalid:443': host + ':' + port },
    // macOS에서는 시스템 키체인에 시험 CA를 설치하지 않는다. Linux 실행기는 임시 CA로 검증한다.
    insecureSkipTLSVerify: local,
    maxRedirects: 0,
    setupTimeout: '5m',
    summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'count'],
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

// 일반 부하 시험은 가장 큰 구간의 회원까지 미리 로그인한다.
export function setup() {
    return login(origin, levels[levels.length - 1], loginTime);
}

// 각 사용자는 한 요청 뒤 0.8~1.2초 쉬며, 단계별 요청 수를 초당 목표치로 고정하지 않는다.
export default function browse(users) {
    if (__ITER === 0) startTime.add(exec.scenario.startTime);
    const user = users[exec.vu.idInTest - 1];
    const paths = pagesFor(user);
    const routes = Object.keys(paths);
    const page = routes[(__ITER + __VU) % routes.length];
    const path = paths[page];
    const elapsed = (Date.now() - exec.scenario.startTime) / 1000;
    const response = http.get(origin + path, {
        timeout: '5s', cookies: { '__Host-baton-access': user.access }, tags: { name: page },
    });
    const failed = !valid(page, response, user);
    if (failed && smoke) console.error('로컬 조회 실패 ' + page + ' HTTP ' + response.status);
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
        counts: Object.fromEntries(pages.map(page => [page, values('ms_' + page + '_' + n).count])),
        p95: Object.fromEntries(pages.map(page => [page, values('ms_' + page + '_' + n)['p(95)']])),
    }));
    return { stdout: JSON.stringify({
        startMs: values('start_ms').value, ramp, login: values('login_ms'), stages,
    }) + '\n' };
}
