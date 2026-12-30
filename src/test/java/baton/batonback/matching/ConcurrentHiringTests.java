package baton.batonback.matching;

import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.matching.application.query.HiringResult.Status;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.Hiring.Report;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.platform.CurrentUser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 서로 다른 트랜잭션이 같은 공고 또는 면접을 갱신할 때 보고와 부수 기록이 함께 확정되는지 검증한다. */
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ConcurrentHiringTests extends HiringSupport {

    /** 공고 관리 화면과 채용 보고 화면에서 같은 버전을 본 경우 먼저 반영된 한 요청만 유효하다. */
    @ParameterizedTest(name = "채용과 동시에 공고 변경 = {0}")
    @EnumSource(value = JobEvent.Type.class, names = {"PAUSED", "BOARD_ON", "CLOSED"})
    void managingJobAndReportingHireUseTheSameVersion(JobEvent.Type action) throws Exception {
        held();
        var report = hire(true);
        long version = report.jobVersion();
        var committed = raceRequests(reportRequest(owner, id, report), jobRequest(action, version));

        assertThat(committed).containsExactlyInAnyOrder(true, false);
        var current = jobs.detail(owner, job);
        assertThat(current.rowVersion()).isEqualTo(version + 1);
        if (committed.getFirst()) {
            assertThat(current.status()).isEqualTo(JobStatus.CLOSED);
            assertThat(events()).containsExactlyInAnyOrder("OPENED", "CLOSED");
            assertReportedOnce(id, teacher);
            // 성공 응답이 유실돼 같은 보고를 다시 전송해도 이전 커밋만 남는다.
            reports.report(owner, id, report);
        } else {
            assertThat(events()).containsExactlyInAnyOrder("OPENED", action.name());
            assertThat(current.status()).isEqualTo(switch (action) {
                case PAUSED -> JobStatus.PAUSED;
                case CLOSED -> JobStatus.CLOSED;
                case BOARD_ON -> JobStatus.OPEN;
                default -> throw new IllegalArgumentException(action.name());
            });
            assertUnreported(id);
            // 원장이 최신 공고를 확인했다. 이미 종료된 공고에는 종료 요청을 다시 붙이지 않는다.
            reports.report(owner, id, hire(current.status() != JobStatus.CLOSED));
        }
        assertReportedOnce(id, teacher);
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
        assertThat(events().stream().filter("CLOSED"::equals).count()).isOne();
    }

    /** 원장의 채용·모집 종료와 운영자의 미채용 대리 보고가 겹쳐도 선택한 결과의 효과만 남는다. */
    @Test
    void ownerAndOperatorCannotLeaveContradictoryOutcomes() throws Exception {
        held();
        var close = hire(true);
        var operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
        var reject = new Report(Outcome.NOT_HIRED, false, null, null);
        var committed = raceRequests(reportRequest(owner, id, close), reportRequest(operator, id, reject));

        assertThat(committed).containsExactlyInAnyOrder(true, false);
        boolean hired = committed.getFirst();
        UUID reporter = hired ? owner.id() : operator.id();
        assertThat(db.queryForObject("select result_reported_by from match_case where id=?", UUID.class, id))
                .isEqualTo(reporter);
        assertThat(db.queryForList("""
                select actor_id from audit_event where target_id=? and action='REPORT_HIRING'
                """, UUID.class, id)).containsExactly(reporter);
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='HIRING_REPORTED'"))
                .isOne();
        assertThat(hiring.detail(owner, id).summary()).isEqualTo(hiring.detail(instructor(), id).summary());
        assertThat(notices("NOT_HIRED")).isEqualTo(hired ? 0 : 1);
        assertThat(active()).isEqualTo(hired ? 2 : 0);
        if (hired) {
            assertReportedOnce(id, teacher);
            assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
            assertThat(events()).containsExactlyInAnyOrder("OPENED", "CLOSED");
        } else {
            assertThat(hiring.detail(owner, id).summary().status()).isEqualTo(Status.NOT_HIRED);
            assertThat(notices("HIRING_CONFIRM_REQUEST")).isZero();
            assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.OPEN);
            assertThat(events()).containsExactly("OPENED");
        }
    }

    /** 두 면접이 같은 공고를 동시에 닫으려 할 때 실패한 쪽의 보고는 최신 상태를 확인한 뒤 따로 처리한다. */
    @Test
    void twoInterviewsCanCloseTheirSharedJobOnlyOnce() throws Exception {
        held();
        var secondTeacher = searching(29000);
        var second = anotherHeldInterview(secondTeacher);
        var report = hire(true);
        var committed = raceRequests(reportRequest(owner, id, report), reportRequest(owner, second, report));

        assertThat(committed).containsExactlyInAnyOrder(true, false);
        UUID pending = committed.getFirst() ? second : id;
        assertUnreported(pending);
        assertReportedOnce(committed.getFirst() ? id : second, committed.getFirst() ? teacher : secondTeacher);
        assertThat(jobs.detail(owner, job).status()).isEqualTo(JobStatus.CLOSED);
        reports.report(owner, pending, hire(false));
        assertReportedOnce(id, teacher);
        assertReportedOnce(second, secondTeacher);
        assertThat(jobs.detail(owner, job).rowVersion()).isEqualTo(report.jobVersion() + 1);
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "CLOSED");
    }

    /** 로그인과 요청 준비를 먼저 마치고 두 스레드에서 각각 독립된 HTTP 요청을 시작한다. */
    private List<Boolean> raceRequests(MockHttpServletRequestBuilder first, MockHttpServletRequestBuilder second)
            throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = pool.submit(() -> sendAtGate(gate, first));
            var right = pool.submit(() -> sendAtGate(gate, second));
            return List.of(left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS));
        }
    }

    /** 도메인에서 발견한 충돌과 DB 반영 중 감지한 충돌 모두 같은 API 오류로 전달되어야 한다. */
    private boolean sendAtGate(CyclicBarrier gate, MockHttpServletRequestBuilder request) throws Exception {
        gate.await(5, TimeUnit.SECONDS);
        var response = mvc.perform(request).andReturn().getResponse();
        if (response.getStatus() == 200) {
            return true;
        }
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(json.readTree(response.getContentAsByteArray()).path("code").asString()).isEqualTo("STATE_CONFLICT");
        return false;
    }

    /** 원장의 직접 보고와 운영자의 대리 보고는 역할별 API를 사용한다. */
    private MockHttpServletRequestBuilder reportRequest(CurrentUser actor, UUID caseId, Report report) {
        String path = actor.role().equals("OPERATOR")
                ? "/api/v1/admin/interviews/{id}/hiring-result" : "/api/v1/interviews/{id}/hiring-result";
        return post(path, caseId).header("Authorization", bearer(actor.id()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(report));
    }

    /** 채용 화면과 같은 공고 버전을 담아 모집 관리 화면에서 보낼 요청을 준비한다. */
    private MockHttpServletRequestBuilder jobRequest(JobEvent.Type action, long version) {
        String path = "/api/v1/job-requests/" + job;
        var request = switch (action) {
            case PAUSED -> post(path + "/pause");
            case CLOSED -> post(path + "/close");
            case BOARD_ON -> patch(path + "/visibility");
            default -> throw new IllegalArgumentException(action.name());
        };
        var body = action == JobEvent.Type.BOARD_ON
                ? Map.of("rowVersion", version, "boardVisible", true) : Map.of("rowVersion", version);
        return request.header("Authorization", bearer(owner.id()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }

    /** 같은 공고에 다른 강사로 별도 면접을 만든다. 진행 기록이 가능하도록 이 면접의 시간만 옮긴다. */
    private UUID anotherHeldInterview(UUID instructorId) {
        var instructor = new CurrentUser(instructorId, "INSTRUCTOR");
        assertThat(batch.fill(job)).isOne();
        var other = db.queryForObject("""
                select id from match_case where job_request_id=? and instructor_id=?
                """, UUID.class, job, instructorId);
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, other);
        responses.respond(owner, other, round, Intent.WANT);
        responses.respond(instructor, other, round, Intent.WANT);
        var slot = proposals.propose(owner, other, 1, times, VENUE).slotIds().getFirst();
        decisions.select(instructor, other, 1, slot);
        decisions.confirm(owner, other, 1, slot);
        db.update("""
                update interview_slot set start_at=start_at-interval '1 day', end_at=end_at-interval '1 day'
                where case_id=?
                """, other);
        attendance.record(owner, other, new Attendance(1, slot, Attendance.Status.HELD, null, null));
        return other;
    }

    /** 보고에 실패하면 매칭, 진행 이력, 감사와 확인 요청 모두 저장 전 상태여야 한다. */
    private void assertUnreported(UUID caseId) {
        assertThat(hiring.detail(owner, caseId).summary().status()).isEqualTo(Status.PENDING);
        assertReportRecords(caseId, 0);
        assertThat(recipients(caseId)).isEmpty();
    }

    /** 성공한 보고는 해당 강사 한 명에게만 확인을 요청한다. */
    private void assertReportedOnce(UUID caseId, UUID recipient) {
        assertThat(hiring.detail(owner, caseId).summary().status()).isEqualTo(Status.AWAITING_CONFIRMATION);
        assertReportRecords(caseId, 1);
        assertThat(recipients(caseId)).containsExactly(recipient);
    }

    /** 다른 매칭에서 남긴 진행 이력과 감사 기록을 제외한다. */
    private void assertReportRecords(UUID caseId, int expected) {
        assertThat(db.queryForObject("""
                select count(*) from progress_event where case_id=? and event_type='HIRING_REPORTED'
                """, Integer.class, caseId)).isEqualTo(expected);
        assertThat(db.queryForObject("""
                select count(*) from audit_event where target_id=? and action='REPORT_HIRING'
                """, Integer.class, caseId)).isEqualTo(expected);
    }

    /** 같은 공고에서도 확인 요청의 수신자는 매칭마다 다르다. */
    private List<UUID> recipients(UUID caseId) {
        return db.queryForList("""
                select recipient_id from notification where case_id=? and kind='HIRING_CONFIRM_REQUEST'
                """, UUID.class, caseId);
    }

    /** 모집을 시작한 이력부터 함께 읽어 중복 종료나 실패한 변경의 흔적을 확인한다. */
    private List<String> events() {
        return db.queryForList("select event_type from job_event where job_request_id=?", String.class, job);
    }
}
