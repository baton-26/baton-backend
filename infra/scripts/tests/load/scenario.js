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

// 응답 형식 오류도 조회 실패에 포함하되 응답 내용은 출력하지 않는다.
function json(response) {
    try { return response.json() || {}; } catch { return {}; }
}

// 로그인 전용 구간이다. 같은 IP의 인증 요청 제한(분당 30회)을 유지한다.
export function setup() {
    const page = http.get(origin + '/', { timeout: '5s' });
    if (page.status !== 200 || !page.body.includes('local-https-verify-google-123456') ||
        !page.body.includes('local-https-verify-naver-123456')) {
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
        const pair = Math.ceil(i / 2);
        users.push({ id, role, access, pair, match: caseId(pair * 2), interview: caseId(pair * 2 + 1) });
        // 두 번째 쌍은 첫 번째 쌍의 실제 ID로 요청해도 존재 여부를 알 수 없어야 한다.
        if (pair === 2) {
            for (const path of ['/recommendations/' + caseId(2), '/interviews/' + caseId(3)]) {
                const denied = http.get(origin + '/api/v1' + path, {
                    timeout: '5s', responseCallback: http.expectedStatuses(404), tags: { name: 'nonparticipant' },
                });
                if (denied.status !== 404 || json(denied).code !== 'RESOURCE_NOT_FOUND')
                    throw new Error('비당사자 접근 차단 실패');
            }
        }
    }
    return users;
}

// SQL에서 만든 공개 시험용 ID만 사용한다. 회원 ID는 실제 로그인 응답으로 대조한다.
function caseId(number) {
    return '00000000-0000-4000-8000-' + String(number).padStart(12, '0');
}

// 오류 화면, 다른 회원의 결과와 익명 상태의 식별자 노출을 모두 실패로 집계한다.
function valid(page, response, user) {
    if (response.status !== 200) return false;
    if (page === 'home') return response.body.includes('<html') && response.body.includes('바톤');
    if (!response.headers['Cache-Control']?.includes('no-store')) return false;
    const data = json(response);
    if (page === 'me') return data.id === user.id && data.role === user.role;
    if (page === 'regions') return data.items?.[0]?.level === 'SIDO';
    if (page === 'jobs') {
        const titles = data.items?.map(job => job.title) ?? [];
        return titles.length === 2 && [700000, 701000].every(base =>
            titles.includes('가상 수학 공고 ' + (base + user.pair)));
    }
    if (page === 'profile') return data.intro === '가상 강사 ' + user.pair && data.searchStatus === 'SEARCHING';
    const interview = page === 'interviews' || page === 'schedule';
    const detail = page === 'match' || page === 'schedule';
    const item = detail ? data.summary : (data.items?.length === 1 && data.items[0]);
    if (item?.id !== (interview ? user.interview : user.match) ||
        item.matchNo !== (interview ? 701000 : 700000) + user.pair) return false;
    if (/"(ownerId|instructorId|email|contact|phone|ownerIntent|instructorIntent|address)"\s*:/.test(response.body)) return false;
    if (page === 'schedule' && ('venue' in data) !== (user.role === 'OWNER')) return false;
    return interview ? item.state === 'SCHEDULING' : item.grade === 'EXACT';
}

// 각 사용자는 한 요청 뒤 0.8~1.2초 쉬며, 단계별 요청 수를 초당 목표치로 고정하지 않는다.
export default function browse(users) {
    if (__ITER === 0) startTime.add(exec.scenario.startTime);
    const user = users[exec.vu.idInTest - 1];
    const paths = {
        home: '/', me: '/api/v1/auth/me', regions: '/api/v1/regions',
        [user.role === 'OWNER' ? 'jobs' : 'profile']:
            user.role === 'OWNER' ? '/api/v1/job-requests' : '/api/v1/instructors/me/profile',
        recommendations: '/api/v1/recommendations', match: '/api/v1/recommendations/' + user.match,
        interviews: '/api/v1/interviews', schedule: '/api/v1/interviews/' + user.interview,
    };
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
