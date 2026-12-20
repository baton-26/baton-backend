package baton.batonback.job;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.academy.application.command.AcademyService;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.job.application.command.JobDraftService;
import baton.batonback.job.domain.JobConditions;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobDraftRepository;
import baton.batonback.job.domain.JobErrorCode;
import baton.batonback.job.domain.JobSlot;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** PostgreSQL의 실제 잠금, 버전 검사와 트랜잭션 경계를 검증한다. */
class JobDraftPersistenceTests extends AuthenticatedApiSupport {

    @Autowired private AcademyService academies;
    @Autowired private JobDraftService jobs;
    @Autowired private JobDraftRepository repository;
    @Autowired private TransactionTemplate transactions;

    private CurrentUser owner;
    private UUID academy;

    /** 각 테스트가 별도의 미인증 학원을 사용한다. */
    @BeforeEach
    void createAcademy() {
        owner = new CurrentUser(member("OWNER"), "OWNER");
        var details = new AcademyDetails(null, null, null, null, null, null, null, null);
        academy = academies.create(owner, details).id();
    }

    /** 새 공고가 먼저 저장되면 삭제 요청은 대기한 뒤 공고를 발견해 거절된다. */
    @Test
    void creationBeforeDeletionPreservesBoth() throws Exception {
        assertBlockedUntilCommit(() -> jobs.create(owner, academy, JobDetails.empty()),
                () -> academies.delete(owner, academy, 0L), JobErrorCode.JOB_REQUEST_EXISTS);
        assertThat(academies.get(owner, academy).id()).isEqualTo(academy);
        assertThat(jobs.list(owner, null, 10).items()).hasSize(1);
    }

    /** 삭제가 먼저라면 뒤에 온 저장 요청은 외래 키 오류 대신 존재하지 않는 학원으로 처리된다. */
    @Test
    void deletionBeforeCreationLeavesNoOrphans() throws Exception {
        assertBlockedUntilCommit(() -> academies.delete(owner, academy, 0L),
                () -> jobs.create(owner, academy, JobDetails.empty()), CommonErrorCode.RESOURCE_NOT_FOUND);
        assertThat(jobs.list(owner, null, 10).items()).isEmpty();
        assertThat(db.queryForObject("select count(*) from job_request where academy_id=?", Integer.class, academy))
                .isZero();
    }

    /** 두 요청이 같은 버전을 읽고 자식 과목만 바꿔도 저장에는 한 쪽만 성공한다. */
    @Test
    void onlyOneConcurrentChildChangeCommits() throws Exception {
        UUID id = jobs.create(owner, academy, JobDetails.empty()).id();
        var bothRead = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> changeSubject(id, "ART", bothRead));
            var second = executor.submit(() -> changeSubject(id, "MUSIC", bothRead));
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        var result = jobs.detail(owner, id);
        assertThat(result.rowVersion()).isEqualTo(1L);
        assertThat(result.conditionVersion()).isEqualTo(2);
        assertThat(result.details().conditions().subjects()).hasSize(1).containsAnyOf("ART", "MUSIC");
    }

    /** 하위 행이 한 번 DB에 반영된 뒤라도 트랜잭션이 실패하면 원래 공고로 돌아간다. */
    @Test
    void parentAndConditionsRollBackTogether() {
        var original = jobs.create(owner, academy, details("ART"));
        transactions.executeWithoutResult(status -> {
            jobs.replace(owner, original.id(), 0, JobDetails.empty());
            assertThat(db.queryForObject("select count(*) from job_slot where job_request_id = ?",
                    Integer.class, original.id())).isZero();
            status.setRollbackOnly();
        });
        assertThat(jobs.detail(owner, original.id())).isEqualTo(original);
    }

    /** 서비스 코드를 통과하지 않는 쓰기에도 시간 중복, 코드, 급여, 알림 외래 키 제약이 적용된다. */
    @Test
    void databaseEnforcesConstraints() {
        UUID id = jobs.create(owner, academy, details("MUSIC")).id();
        String slot = "insert into job_slot(job_request_id, weekday, start_min, end_min) values (?, 3, ?, ?)";
        db.update(slot, id, 600, 660);
        assertThatThrownBy(() -> db.update(slot, id, 599, 630)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(slot, id, 660, 660)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("insert into job_subject values (?, 'UNKNOWN')", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("update job_request set pay_min=2, pay_max=1 where id=?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
                insert into notification(id, recipient_id, event_key, kind, job_request_id, created_at)
                values (?, ?, 'draft-test', 'JOB_AUTO_PAUSED', ?, now())
                """, UUID.randomUUID(), owner.id(), UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 첫 트랜잭션이 실제로 다음 요청을 막고 있는지 PostgreSQL에서 확인한 후에만 커밋한다. */
    private void assertBlockedUntilCommit(Runnable first, Runnable next, ErrorCode expected) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            var waiting = transactions.execute(status -> {
                first.run();
                var second = executor.submit(() -> {
                    try {
                        next.run();
                        return null;
                    } catch (BusinessException conflict) {
                        return conflict.errorCode();
                    }
                });
                await().pollInSameThread().atMost(5, TimeUnit.SECONDS).until(() -> db.queryForObject("""
                        select exists(select 1 from pg_locks
                            where not granted and pg_backend_pid() = any(pg_blocking_pids(pid)))
                        """, Boolean.class));
                return second;
            });
            assertThat(waiting.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
        }
    }

    /** 두 저장을 같은 행 버전에서 시작해 JPA가 나중의 UPDATE를 거절하는지 검사한다. */
    private boolean changeSubject(UUID id, String subject, CyclicBarrier bothRead) {
        try {
            transactions.executeWithoutResult(status -> {
                var current = repository.get(id, List.of(academy));
                try {
                    bothRead.await(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                repository.update(current.replace(0, details(subject), Instant.now(), text -> false, region -> true));
            });
            return true;
        } catch (OptimisticLockingFailureException expected) {
            return false;
        }
    }

    /** 과목, 대상, 시간표가 모두 있는 검증용 초안 양식이다. */
    private JobDetails details(String subject) {
        var conditions = new JobConditions(List.of(subject), null, List.of("ADULT"), null, null,
                List.of(new JobSlot(3, 540, 600)), null, null, false, null, null, null, null, null, null, null);
        return new JobDetails("오전 수업", null, null, false, null, null, conditions);
    }
}
