// 일반 부하와 배포 시험에서만 사용하는 가상 회원과 조회 응답 검사다.
import http from 'k6/http';
import { sleep } from 'k6';

// 응답 형식 오류도 조회 실패에 포함하되 응답 내용은 출력하지 않는다.
function json(response) {
    try { return response.json() || {}; } catch { return {}; }
}

// 로그인 전용 구간이다. 같은 IP의 인증 요청 제한(분당 30회)을 유지한다.
export function login(origin, count, loginTime) {
    const page = http.get(origin + '/', { timeout: '5s' });
    if (page.status !== 200 || !page.body.includes('local-https-verify-google-123456') ||
        !page.body.includes('local-https-verify-naver-123456')) {
        throw new Error('시험 사이트 표식이 없습니다.');
    }
    const users = [];
    const ids = new Set();
    for (let i = 1; i <= count; i++) {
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
export function valid(page, response, user) {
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

// 회원 역할에 맞는 시험용 조회 경로만 쓴다.
export function pagesFor(user) {
    return {
        home: '/', me: '/api/v1/auth/me', regions: '/api/v1/regions',
        [user.role === 'OWNER' ? 'jobs' : 'profile']:
            user.role === 'OWNER' ? '/api/v1/job-requests' : '/api/v1/instructors/me/profile',
        recommendations: '/api/v1/recommendations', match: '/api/v1/recommendations/' + user.match,
        interviews: '/api/v1/interviews', schedule: '/api/v1/interviews/' + user.interview,
    };
}
