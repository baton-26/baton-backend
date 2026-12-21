package baton.batonback.matching;

import baton.batonback.matching.application.command.InterviewChanges;
import baton.batonback.matching.application.command.InterviewDecisions;
import baton.batonback.matching.application.command.InterviewProposals;
import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 실제 추천과 양측 응답을 거친 테스트 전용 면접 한 건을 준비한다. */
abstract class InterviewSupport extends RecommendationSupport {

    protected static final String ADDRESS = "테스트로 77길 3층";
    protected static final String VENUE = "비공개 화상 면접실";
    @Autowired protected RecommendationBatch batch;
    @Autowired protected RecommendationResponses responses;
    @Autowired protected InterviewProposals proposals;
    @Autowired protected InterviewDecisions decisions;
    @Autowired protected InterviewChanges changes;
    protected UUID id;
    protected Instant start;
    protected List<Time> times;

    /** 세 후보는 현재 시각보다 한 시간 이상 뒤에 시작하도록 맞춘다. */
    @BeforeEach
    void arrangeInterview() {
        db.update("update academy set address=? where id=?", ADDRESS, academy);
        id = match(job);
        start = Instant.ofEpochSecond((Instant.now().getEpochSecond() / 1800 + 4) * 1800);
        times = List.of(time(0, 30), time(30, 90), time(120, 150));
    }

    /** 첫 번째 후보가 끝나는 시각에 두 번째 후보가 시작해도 겹치지 않는다. */
    protected Time time(int from, int to) {
        return new Time(start.plusSeconds(from * 60L), start.plusSeconds(to * 60L));
    }

    /** 공고 한 건을 양측 희망 단계까지 진행한다. */
    protected UUID match(UUID jobId) {
        assertThat(batch.fill(jobId)).isOne();
        var caseId = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, jobId);
        var round = db.queryForObject("select id from match_round where case_id=? and closed_at is null",
                UUID.class, caseId);
        responses.respond(owner, caseId, round, Intent.WANT);
        responses.respond(instructor(), caseId, round, Intent.WANT);
        return caseId;
    }

    /** 실제 원장과 강사가 첫 후보를 차례로 확인한다. */
    protected UUID confirmInterview() {
        var slot = proposals.propose(owner, id, 1, times, VENUE).slotIds().getFirst();
        decisions.select(instructor(), id, 1, slot);
        decisions.confirm(owner, id, 1, slot);
        return slot;
    }

    /** 로그인한 당사자의 면접 변경 요청을 실제 인증 필터로 보낸다. */
    protected ResultActions decision(UUID actor, String action, String body) throws Exception {
        return mvc.perform(post("/api/v1/interviews/" + id + "/" + action)
                .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 강사와 원장이 같은 시간과 회차를 지목하도록 요청 본문을 만든다. */
    protected String choice(int version, UUID slot) {
        return """
                {"scheduleVersion":%d,"slotId":"%s"}
                """.formatted(version, slot);
    }

    /** 두 요청이 서로 다른 트랜잭션을 열도록 시작점만 동기화한다. */
    protected List<Boolean> race(Runnable first, Runnable second) throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = pool.submit(() -> runAtGate(gate, first));
            var right = pool.submit(() -> runAtGate(gate, second));
            return List.of(left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS));
        }
    }

    /** 먼저 처리된 요청으로 인한 상태 충돌만 예상한 실패로 인정한다. */
    private boolean runAtGate(CyclicBarrier gate, Runnable action) throws Exception {
        gate.await(5, TimeUnit.SECONDS);
        try {
            action.run();
            return true;
        } catch (baton.batonback.shared.BusinessException conflict) {
            assertThat(conflict.errorCode()).isEqualTo(baton.batonback.shared.CommonErrorCode.STATE_CONFLICT);
            return false;
        }
    }

    /** 다른 테스트의 매칭을 제외한 결과만 센다. */
    protected int count(String sql) {
        return db.queryForObject(sql, Integer.class, id);
    }

    /** 시간을 기다리지 않고 현재 회차의 모든 후보를 과거로 이동한다. */
    protected void expireAll() {
        db.update("""
                update interview_slot s set start_at=start_at-interval '1 day', end_at=end_at-interval '1 day'
                from interview i where i.case_id=s.case_id and s.schedule_version=i.schedule_version and s.case_id=?
                """, id);
    }
}
