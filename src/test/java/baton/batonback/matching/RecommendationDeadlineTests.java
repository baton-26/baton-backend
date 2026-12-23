package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.application.command.RecommendationResponses;
import baton.batonback.matching.application.command.ResponseDeadlineSweep;
import baton.batonback.matching.application.port.ResponseDeadlines;
import baton.batonback.matching.domain.matchcase.MatchCase.Intent;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** 실제 PostgreSQL에서 기한 점검의 반복·경합·지연과 회차별 트랜잭션을 확인한다. */
@TestPropertySource(properties = "baton.matching.deadline-delay=PT5M")
class RecommendationDeadlineTests extends RecommendationSupport {

    @Autowired private RecommendationBatch batch;
    @Autowired private RecommendationResponses responses;
    @Autowired private ResponseDeadlineSweep sweep;
    @Autowired private ResponseDeadlines deadlines;
    private UUID id;
    private UUID round;

    /** 실제 추천과 알림을 만든 뒤 테스트별로 응답 기간만 조정한다. */
    @BeforeEach
    void recommend() {
        assertThat(batch.fill(job)).isOne();
        id = matchFor(job);
        round = db.queryForObject("select id from match_round where case_id=?", UUID.class, id);
    }

    /** 처음 생성한 한 건의 매칭을 찾는다. */
    private UUID matchFor(UUID jobId) {
        return db.queryForObject("select id from match_case where job_request_id=?", UUID.class, jobId);
    }

    /** 최대 열두 시간의 야간 유예 후에도 응답할 시간이 남게 한다. */
    private void dueSoon() {
        db.update("""
                update match_round set sent_at=now()-interval '30 hours', expires_at=now()+interval '20 hours'
                where id=?
                """, round);
    }

    /** 기한이 한 시간 지난 상태로 만들어 정기 작업 지연을 재현한다. */
    private void expire(UUID caseId) {
        db.update("""
                update match_round set sent_at=now()-interval '49 hours', expires_at=now()-interval '1 hour'
                where case_id=? and closed_at is null
                """, caseId);
    }

    /** 현재 매칭에 같은 사건이 여러 번 기록되는지 검사한다. */
    private int count(String sql) {
        return db.queryForObject(sql, Integer.class, id);
    }

    /** 한쪽만 미응답이면 그쪽에만 한 번 안내하고 응답 후 남은 이메일을 취소한다. */
    @Test
    void remindsOnlyUnansweredOnceThenCancelsPendingMail() {
        dueSoon();
        responses.respond(owner, id, round, Intent.WANT);
        sweep.run();
        sweep.run();
        assertThat(responses.checkDeadline(id, round)).isFalse();
        assertThat(db.queryForList("""
                select n.recipient_id from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.kind='RESPONSE_DUE_SOON' and d.delivery_state='PENDING'
                """, UUID.class, id)).containsExactly(teacher);
        responses.respond(instructor(), id, round, Intent.WANT);
        assertThat(responses.checkDeadline(id, round)).isFalse();
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and d.delivery_state='PENDING'
                """)).isZero();
        assertThat(count("select count(*) from notification where case_id=? and kind='MATCH_ENDED'")).isZero();
    }

    /** 수신 거부도 서비스 안에서는 안내하며 희망을 누르면 자신의 안내만 중단한다. */
    @Test
    void remindsBothAndHonorsEmailPreferences() {
        dueSoon();
        db.update("update account set notify_email=false where id=?", teacher);
        sweep.run();
        sweep.run();
        assertThat(db.queryForList("""
                select n.recipient_id from notification n where n.case_id=? and n.kind='RESPONSE_DUE_SOON'
                """, UUID.class, id)).containsExactlyInAnyOrder(owner.id(), teacher);
        assertThat(db.queryForList("""
                select n.recipient_id from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.kind='RESPONSE_DUE_SOON' and d.delivery_state='PENDING'
                """, UUID.class, id)).containsExactly(owner.id());
        responses.respond(owner, id, round, Intent.WANT);
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.kind='RESPONSE_DUE_SOON' and d.delivery_state='SKIPPED'
                """)).isEqualTo(2);
    }

    /** 점검 대상을 읽은 직후 회차가 대체되어도 새 회차의 응답·이메일을 건드리지 않는다. */
    @Test
    void replacedRoundCancelsOnlyItsOwnRequests() {
        dueSoon();
        sweep.run();
        // 조건 재확인 기능에서 만드는 대체 회차와 신규 발송 대기를 재현한다.
        var next = UUID.randomUUID();
        db.update("update match_round set outcome='REPLACED', closed_at=now() where id=?", round);
        db.update("""
                insert into match_round (id, case_id, round_no, kind, changed_side, sent_at, expires_at,
                    job_version, instructor_version, snapshot, match_grade)
                select ?, case_id, 2, 'RECONFIRM', 'OWNER', now()-interval '28 hours', now()+interval '20 hours',
                    job_version+1, instructor_version, snapshot, match_grade from match_round where id=?
                """, next, round);
        assertThat(responses.checkDeadline(id, next)).isTrue();
        assertThat(responses.checkDeadline(id, round)).isFalse();
        assertThat(db.queryForList("""
                select n.event_key from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and d.delivery_state='PENDING'
                """, String.class, id)).containsExactly("RESPONSE_DUE_SOON:" + next, "RESPONSE_DUE_SOON:" + next);
        assertThat(count("select count(*) from match_round where case_id=? and outcome='REPLACED'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='MATCH_ENDED'")).isZero();
    }

    /** 이미 접근이 막힌 추천에는 기한 안내를 만들지 않는다. */
    @Test
    void blockedPairGetsNoReminder() {
        dueSoon();
        db.update("insert into account_block(id,blocker_id,blocked_id,started_at) values (?,?,?,now())",
                UUID.randomUUID(), owner.id(), teacher);
        sweep.run();
        assertThat(count("select count(*) from notification where case_id=? and kind='RESPONSE_DUE_SOON'")).isZero();
    }

    /** 기한이 짧은 추천도 도착 안내는 있지만 기한 안내는 발송하지 않는다. */
    @Test
    void skipsShortWindowsButStillExpiresThem() {
        db.update("update match_round set sent_at=now(), expires_at=now()+interval '24 hours' where id=?", round);
        sweep.run();
        assertThat(responses.checkDeadline(id, round)).isFalse();
        assertThat(count("select count(*) from notification where case_id=? and kind='RESPONSE_DUE_SOON'")).isZero();
        db.update("update match_round set sent_at=now()-interval '2 hours', expires_at=now() where id=?", round);
        sweep.run();
        assertExpiredOnce();
    }

    /** 지연 실행이라도 원래 기한을 기준으로 끝내고 같은 조합은 중요 조건 변경 전까지 기다린다. */
    @Test
    void delayedExpiryRespectsCooldownAndProtectsNewRound() {
        db.update("update job_request set condition_changed_at=now()-interval '4 days' where id=?", job);
        db.update("update instructor_profile set condition_changed_at=now()-interval '4 days' where account_id=?", teacher);
        dueSoon();
        sweep.run();
        expire(id);
        sweep.run();
        sweep.run();
        assertExpiredOnce();
        assertThat(batch.fill(job)).isZero();

        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(31500), null, null);
        assertThat(batch.fill(job)).isOne();
        assertThat(responses.checkDeadline(id, round)).isFalse();
        assertThat(count("select count(*) from match_round where case_id=? and round_no=2 and closed_at is null")).isOne();
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and d.delivery_state='PENDING'
                """)).isEqualTo(2);
    }

    /** 종료 시각·이력·양측 알림에 중복과 누락이 없고 메일 대기가 남지 않아야 한다. */
    private void assertExpiredOnce() {
        assertThat(count("""
                select count(*) from match_case m join match_round r on r.case_id=m.id
                where m.id=? and m.state='CLOSED' and m.close_reason='NOT_MATCHED' and r.outcome='NOT_MATCHED'
                  and m.closed_at=r.expires_at and r.closed_at=r.expires_at
                """)).isOne();
        assertThat(count("""
                select count(*) from progress_event p join match_round r on r.case_id=p.case_id
                where p.case_id=? and p.event_type='MATCH_ENDED' and p.occurred_at=r.expires_at
                """)).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='MATCH_ENDED'",
                UUID.class, id)).containsExactlyInAnyOrder(owner.id(), teacher);
        assertThat(count("""
                select count(*) from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and d.delivery_state='PENDING'
                """)).isZero();
    }

    /** 늦은 응답과 점검이 겹치더라도 둘 중 한 트랜잭션만 만료를 기록한다. */
    @Test
    void lateAnswerRacesWithExpiry() throws Exception {
        responses.respond(owner, id, round, Intent.WANT);
        db.update("update match_round set sent_at=now()-interval '48 hours', expires_at=now() where id=?", round);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var answer = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                try {
                    return responses.respond(instructor(), id, round, Intent.WANT).isEmpty();
                } catch (BusinessException conflict) {
                    return conflict.errorCode() == CommonErrorCode.STATE_CONFLICT;
                }
            });
            var scan = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return sweep.run();
            });
            assertThat(answer.get(10, TimeUnit.SECONDS)).isTrue();
            scan.get(10, TimeUnit.SECONDS);
        }
        assertExpiredOnce();
        assertThat(count("select count(*) from interview where case_id=?")).isZero();
        assertThat(count("select count(*) from match_round where case_id=? and instructor_intent is null")).isOne();
    }

    /** 다른 연결에서 작업 잠금을 가지고 있으면 실행을 건너뛰고 해제 직후 재개한다. */
    @Test
    void runningSweepDoesNotBlockAnotherServer() {
        expire(id);
        tx.executeWithoutResult(status -> {
            assertThat(deadlines.tryStart()).isTrue();
            assertThat(CompletableFuture.supplyAsync(sweep::run).orTimeout(5, TimeUnit.SECONDS).join()).isZero();
            assertThat(count("select count(*) from match_case where id=? and state='RESPONDING'")).isOne();
        });
        sweep.run();
        assertExpiredOnce();
    }

    /** 종료 알림 저장 실패는 해당 매칭만 되돌리며 뒤의 회차는 처리하고 다음 주기에 재시도한다. */
    @Test
    void failedNoticeRollsBackOnlyOneRound() {
        var another = open();
        assertThat(batch.fill(another)).isOne();
        var second = matchFor(another);
        expire(id);
        expire(second);
        db.execute("alter table notification add constraint test_deadline_notice check (case_id <> '" + id
                + "' or kind <> 'MATCH_ENDED')");
        try {
            sweep.run();
            assertThat(count("select count(*) from match_case where id=? and state='RESPONDING'")).isOne();
            assertThat(count("select count(*) from progress_event where case_id=? and event_type='MATCH_ENDED'")).isZero();
            assertThat(db.queryForObject("select state from match_case where id=?", String.class, second)).isEqualTo("CLOSED");
        } finally {
            db.execute("alter table notification drop constraint test_deadline_notice");
        }
        sweep.run();
        assertExpiredOnce();
    }

    /** 같은 기한의 다음 회차는 앞쪽 회차가 닫혀도 두 번째 키로 이어서 찾는다. */
    @Test
    void stableCursorForEqualDeadlines() {
        var another = open();
        assertThat(batch.fill(another)).isOne();
        var second = matchFor(another);
        db.update("""
                update match_round set sent_at=now()-interval '49 hours', expires_at=now()-interval '1 hour'
                where case_id in (?, ?)
                """, id, second);
        tx.executeWithoutResult(status -> {
            var until = Instant.now();
            var first = deadlines.due(until, null, 1).getFirst();
            assertThat(responses.checkDeadline(first.caseId(), first.roundId())).isTrue();
            var next = deadlines.due(until, first, 1).getFirst();
            assertThat(first.expiresAt()).isEqualTo(next.expiresAt());
            assertThat(new UUID[]{first.caseId(), next.caseId()}).containsExactlyInAnyOrder(id, second);
        });
        sweep.run();
        assertExpiredOnce();
    }

    /** 모집 중지·종료·마감 이후에는 다른 강사가 있어도 빈자리를 채우지 않는다. */
    @Test
    void vacancyCannotReopenStoppedRecruitment() {
        searching(31500);
        db.update("update job_request set status='PAUSED' where id=?", job);
        expire(id);
        sweep.run();
        assertExpiredOnce();
        assertThat(batch.fill(job)).isZero();
        db.update("update job_request set status='CLOSED' where id=?", job);
        assertThat(batch.fill(job)).isZero();
        db.update("update job_request set status='OPEN', closes_at=now() where id=?", job);
        assertThat(batch.fill(job)).isZero();
        assertThat(db.queryForObject("select count(*) from match_case where job_request_id=?", Integer.class, job)).isOne();
    }
}
