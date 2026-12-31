// 배포 시험은 예상한 실패율에 도달해도 정상 복귀까지 같은 주기로 관측한다.
import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Trend } from 'k6/metrics';
import { login, pagesFor, valid } from './members.js';

const local = __ENV.MODE === 'local';
const port = Number(__ENV.PORT);
const members = Number(__ENV.MEMBERS);
const seconds = Number(__ENV.SECONDS);
if (!(local && Number.isInteger(port) && port > 1023 && port <= 65535) &&
    !(__ENV.MODE === 'ec2' && port === 18443)) throw new Error('격리된 대상만 허용합니다.');
if (![2, 10, 50, 100].includes(members) || ![60, 100, 120, 180].includes(seconds))
    throw new Error('지원하지 않는 비교 조건입니다.');

const origin = 'https://load.baton.invalid';
const duration = seconds + 's';
const loginTime = new Trend('login_ms', true);
export const options = {
    hosts: { 'load.baton.invalid:443': (local ? '127.0.0.1' : '10.74.3.10') + ':' + port },
    insecureSkipTLSVerify: local, maxRedirects: 0, setupTimeout: '5m',
    scenarios: {
        browse: { executor: 'constant-vus', vus: members, duration, exec: 'browse', gracefulStop: '8s' },
        // 요청 하나가 지연되어도 다음 관측 요청을 예정대로 시작한다.
        probe: { executor: 'constant-arrival-rate', rate: 4, timeUnit: '1s', preAllocatedVUs: 24,
            duration, exec: 'probe', gracefulStop: '8s' },
    },
};

// 시험용 사이트 표식, 계정 분리, 대상별 가시성 검사를 통과해야 부하를 시작한다.
export function setup() {
    return login(origin, members, loginTime);
}

// 사용자별 첫 요청은 서로 다른 경로에서 시작한다. 대기 시간도 두 방식에서 동일하게 유지한다.
export function browse(users) {
    const index = (exec.vu.idInTest - 1) % members;
    const user = users[index];
    const paths = pagesFor(user);
    const pages = Object.keys(paths);
    const page = pages[(exec.vu.iterationInScenario + index) % pages.length];
    observe('browse', page, paths[page], user);
    sleep(1);
}

// 웹과 인증 API를 한 쌍으로 시작한다. 지연된 요청이 다른 경로의 표본을 막지 않는다.
export function probe(users) {
    const user = users[0];
    const start = Date.now();
    const responses = http.batch(['/', '/api/v1/auth/me'].map(path => ({
        method: 'GET', url: origin + path, params: params(user),
    })));
    record('probe', 'home', start, responses[0], user);
    record('probe', 'me', start, responses[1], user);
}

// 이전 응답의 쿠키나 실제 브라우저 인증 정보에 의존하지 않는다.
function params(user) {
    return { timeout: '5s', cookies: { '__Host-baton-access': user.access } };
}

// 일반 사용자 요청도 관측 요청과 똑같은 성공 기준으로 분류한다.
function observe(group, page, path, user) {
    const start = Date.now();
    const response = http.get(origin + path, params(user));
    record(group, page, start, response, user);
}

// 상태·시각·지연만 기록한다. URL, 사용자 ID, 쿠키, 응답 본문과 오류 원문은 저장하지 않는다.
function record(group, page, start, response, user) {
    const status = response.status;
    const failure = valid(page, response, user) ? 'ok' :
        status === 0 ? ([1050, 1211].includes(response.error_code) ? 'timeout' : 'connection') :
        status === 401 ? 'session' : status === 200 ? 'content' : 'http';
    console.log(JSON.stringify([start, group, page, status, failure, response.timings.duration]));
}

// 부하 발생기가 예약된 관측 요청을 누락한 경우 별도로 표시한다.
export function handleSummary(data) {
    return { stdout: JSON.stringify({ dropped: data.metrics.dropped_iterations?.values.count ?? 0 }) + '\n' };
}
