package baton.batonback.job;

import baton.batonback.job.application.command.JobAutoPause;
import baton.batonback.job.application.command.JobDeadlineSweep;
import baton.batonback.job.application.port.JobDeadlines;
import baton.batonback.job.domain.JobDeadline;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.notification.api.JobNotifications;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

/** 실제 PostgreSQL 연결로 작업 잠금, 공고별 독립 커밋, 조건부 갱신 및 재시도를 검증한다. */
class JobDeadlinePersistenceTests extends RecruitmentSupport {

    @Autowired private JobDeadlines deadlines;
    @Autowired private JobDeadlineSweep sweep;
    @Autowired private JobAutoPause worker;
    @Autowired private TransactionTemplate transactions;
    @MockitoSpyBean private JobNotifications notices;

    /** 검증 도중 실패해도 이 학원의 마감 건이 다음 테스트의 전체 처리 수에 섞이지 않게 한다. */
    @AfterEach
    void isolateDueJobs() {
        db.update("update job_request set status='CLOSED' where academy_id=? and status='OPEN'", academy);
    }

    /** 먼저 시작한 서버가 있으면 다른 서버는 기다리지 않는다. 롤백 뒤에는 다음 실행이 가능하다. */
    @Test
    void rejectsOverlappingSweepAndReleasesLockOnRollback() {
        openJob();
        expire();
        transactions.executeWithoutResult(tx -> {
            assertThat(deadlines.tryStart()).isTrue();
            var concurrent = CompletableFuture.supplyAsync(sweep::run).orTimeout(5, TimeUnit.SECONDS);
            assertThat(concurrent.join()).isZero();
            assertThat(events()).containsExactly("OPENED");
            tx.setRollbackOnly();
        });
        assertThat(sweep.run()).isOne();
        assertThat(sweep.run()).isZero();
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "AUTO_PAUSED");
    }

    /** 같은 시각에 마감된 101건을 두 페이지로 처리해도 건너뛰거나 중복하지 않는다. */
    @Test
    void progressesAcrossPagesWithIdenticalTimestamps() {
        db.update("""
                insert into job_request(id, academy_id, status, closes_at, created_at, updated_at)
                select gen_random_uuid(), ?, 'OPEN', now() - interval '1 second', now(), now()
                from generate_series(1,101)
                """, academy);
        assertThat(sweep.run()).isEqualTo(101);
        assertThat(sweep.run()).isZero();
        assertThat(db.queryForObject("""
                select count(*) from job_request where academy_id=? and status='PAUSED' and row_version=1
                """, Integer.class, academy)).isEqualTo(101);
        assertThat(db.queryForObject("select count(*) from notification where recipient_id=?",
                Integer.class, owner.id())).isEqualTo(101);
        assertThat(jobs.detail(owner, id).status()).isEqualTo(JobStatus.DRAFT);
    }

    /** 서버의 자동 중지 이력에 사람이 처리한 것처럼 ID를 넣으면 DB에서 거절한다. */
    @Test
    void databaseRejectsManualActorForAutomaticPause() {
        assertThatThrownBy(() -> db.update("""
                insert into job_event(id, job_request_id, actor_id, event_type, condition_version, occurred_at)
                values (?, ?, ?, 'AUTO_PAUSED', 1, now())
                """, UUID.randomUUID(), id, owner.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(events()).isEmpty();
    }

    /** 다른 학원으로 잘못 연결된 후보로는 상태를 바꾸거나 원장에게 알리지 않는다. */
    @Test
    void ignoresCandidateWithUnrelatedAcademy() {
        openJob();
        expire();
        var actual = findCandidate();
        var wrongAcademy = new JobDeadline(id, UUID.randomUUID(), actual.closesAt(),
                actual.conditionVersion(), actual.rowVersion());
        assertThat(worker.pause(wrongAcademy)).isFalse();
        assertThat(jobs.detail(owner, id).status()).isEqualTo(JobStatus.OPEN);
        assertThat(events()).containsExactly("OPENED");
        assertThat(notificationCount()).isZero();
    }

    /** 자동 중지 대상을 읽은 뒤 종료했으면 상태·이력·알림을 모두 그대로 둔다. */
    @Test
    void neverOverwritesAnOwnerClose() {
        openJob();
        assertThat(sweep.run()).isZero();
        expire();
        var candidate = findCandidate();
        jobs.change(owner, id, 1, JobEvent.Type.CLOSED);
        assertThat(worker.pause(candidate)).isFalse();
        assertThat(sweep.run()).isZero();
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "CLOSED");
        assertThat(jobs.detail(owner, id).status()).isEqualTo(JobStatus.CLOSED);
        assertThat(notificationCount()).isZero();
    }

    /** 원장이 먼저 마감을 연장하는 사이 정기 작업이 같은 행을 기다렸다가 최신 값을 다시 확인한다. */
    @Test
    void concurrentExtensionWinsAgainstPreviouslySelectedDeadline() throws Exception {
        openJob();
        expire();
        var candidate = findCandidate();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = transactions.execute(tx -> {
                jobs.extendDeadline(owner, id, 1, deadline);
                var waiting = executor.submit(() -> worker.pause(candidate));
                await().pollInSameThread().atMost(5, TimeUnit.SECONDS).until(() -> db.queryForObject("""
                        select exists(select 1 from pg_locks where not granted
                            and pg_backend_pid() = any(pg_blocking_pids(pid)))
                        """, Boolean.class));
                return waiting;
            });
            assertThat(result.get(10, TimeUnit.SECONDS)).isFalse();
        }
        var latest = jobs.detail(owner, id);
        assertThat(latest.status()).isEqualTo(JobStatus.OPEN);
        assertThat(latest.details().closesAt()).isEqualTo(deadline);
        assertThat(events()).containsExactly("OPENED");
        assertThat(notificationCount()).isZero();
    }

    /** 오래된 후보를 다시 처리해도 중복되지 않으며, 재시도한 알림도 같은 사건이면 한 건이다. */
    @Test
    void repeatedCandidateAndRepeatedEventAreIdempotent() {
        openJob();
        expire();
        var candidate = findCandidate();
        assertThat(worker.pause(candidate)).isTrue();
        assertThat(worker.pause(candidate)).isFalse();
        UUID eventId = db.queryForObject("""
                select id from job_event where job_request_id=? and event_type='AUTO_PAUSED'
                """, UUID.class, id);
        transactions.executeWithoutResult(tx -> notices.autoPaused(owner.id(), id, eventId, Instant.now()));
        assertThat(notificationCount()).isOne();
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "AUTO_PAUSED");
    }

    /** 한 공고의 알림 저장에 실패하면 그 공고만 되돌리고 다음 공고를 처리한다. */
    @Test
    void failedNoticeRollsBackOneJobAndRetriesOnNextSweep() {
        openJob();
        expire();
        var other = jobs.create(owner, academy, JobFixtures.complete(deadline));
        jobs.change(owner, other.id(), 0, JobEvent.Type.OPENED);
        db.update("update job_request set closes_at=now() - interval '1 second' where id=?", other.id());
        // 설정할 때만 트랜잭션 프록시 안의 스파이를 사용하고, 실행할 때는 실제 프록시를 통과한다.
        JobNotifications target = AopTestUtils.getUltimateTargetObject(notices);
        doThrow(new IllegalStateException("알림 저장 실패 재현")).doCallRealMethod()
                .when(target).autoPaused(eq(owner.id()), eq(id), any(), any());
        assertThat(sweep.run()).isOne();
        assertThat(events()).containsExactly("OPENED");
        assertThat(notificationCount()).isZero();
        assertThat(jobs.detail(owner, id).status()).isEqualTo(JobStatus.OPEN);
        assertThat(jobs.detail(owner, id).rowVersion()).isEqualTo(1);
        assertThat(jobs.detail(owner, other.id()).status()).isEqualTo(JobStatus.PAUSED);

        assertThat(sweep.run()).isOne();
        assertThat(events()).containsExactlyInAnyOrder("OPENED", "AUTO_PAUSED");
        assertThat(notificationCount()).isOne();
    }

    /** 현재 공고의 목록 조회와 자동 중지 실행 사이에 다른 요청을 끼워 넣을 수 있도록 분리한다. */
    private JobDeadline findCandidate() {
        return transactions.execute(tx -> deadlines.due(Instant.now(), null, 100)
                .stream().filter(job -> job.id().equals(id)).findFirst().orElseThrow());
    }

    /** 다른 학원과 공고의 알림은 제외한다. */
    private int notificationCount() {
        return db.queryForObject("select count(*) from notification where job_request_id=?", Integer.class, id);
    }
}
