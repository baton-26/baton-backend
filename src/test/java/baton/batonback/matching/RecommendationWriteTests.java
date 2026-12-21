package baton.batonback.matching;

import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.matching.application.command.RecommendOne;
import baton.batonback.matching.application.command.RecommendationBatch;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 트랜잭션, 고유 제약과 두 종류의 잠금이 추천을 일관되게 저장하는지 확인한다. */
class RecommendationWriteTests extends RecommendationSupport {

    @Autowired private RecommendOne writer;
    @Autowired private MatchRepository matches;
    @Autowired private RecommendationBatch batch;

    /** 한 회차에서 두 사람의 서비스 알림을 만들고 수신 거부는 메일에만 적용한다. */
    @Test
    void storesAnonymousRoundAndBothNotificationsOnce() {
        db.update("update account set notify_new_match=false where id=?", teacher);
        assertThat(batch.fill(job)).isOne();
        assertThat(batch.fill(job)).isZero();
        var match = caseId();
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='RECOMMENDED'", match))
                .isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='NEW_MATCH'", match)).isEqualTo(2);
        assertThat(db.queryForObject("""
                select d.delivery_state from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.recipient_id=?
                """, String.class, match, teacher)).isEqualTo("SKIPPED");
        assertThat(db.queryForObject("""
                select d.delivery_state from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.recipient_id=?
                """, String.class, match, owner.id())).isEqualTo("PENDING");
        String snapshot = db.queryForObject("select snapshot::text from match_round where case_id=?", String.class, match);
        assertThat(snapshot).contains("ART", "HOURLY").doesNotContain("은하", "0541112222", "비공개 소개",
                owner.id().toString(), teacher.toString(), academy.toString(), job.toString());
        assertThatThrownBy(() -> db.update("""
                insert into match_round (id, case_id, round_no, kind, sent_at, expires_at, job_version,
                    instructor_version, snapshot, match_grade)
                select ?, case_id, 2, kind, sent_at, expires_at, job_version, instructor_version, snapshot, match_grade
                from match_round where case_id=?
                """, UUID.randomUUID(), match)).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 자리가 다 차면 다음 순위를 보류하고 면접 후 결과 대기 중이면 빈자리로 인정한다. */
    @Test
    void fillsOnlyVacanciesAndRanksAcrossAllCandidates() {
        var near = searching(31000);
        var far = searching(40000);
        searching(28000);
        searching(27000);
        searching(26000);
        assertThat(batch.sweep()).isEqualTo(5);
        assertThat(selected()).hasSize(5).contains(near).doesNotContain(far);
        db.update("update match_case set state='INTERVIEWING' where job_request_id=? and instructor_id=?", job, teacher);
        assertThat(batch.fill(job)).isZero();
        db.update("update match_case set hiring_outcome='UNDECIDED' where job_request_id=? and instructor_id=?", job, teacher);
        assertThat(batch.fill(job)).isOne();
        assertThat(selected()).contains(far);
    }

    /** 재추천은 이전 번호, 조건 사본, 종료 이력을 덮어쓰지 않는다. */
    @Test
    void reusesNumberAndPreservesPriorRound() {
        assertThat(batch.fill(job)).isOne();
        var match = caseId();
        var number = db.queryForObject("select match_no from match_case where id=?", Integer.class, match);
        db.update("update match_round set outcome='NOT_MATCHED', closed_at=now() where case_id=?", match);
        db.update("update match_case set state='CLOSED', close_reason='NOT_MATCHED', closed_at=now() where id=?", match);
        assertThat(batch.fill(job)).isZero();
        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(32500), null, null);
        assertThat(batch.fill(job)).isOne();
        assertThat(caseId()).isEqualTo(match);
        assertThat(db.queryForObject("select match_no from match_case where id=?", Integer.class, match)).isEqualTo(number);
        assertThat(db.queryForList("select match_grade from match_round where case_id=? order by round_no",
                String.class, match)).containsExactly("EXACT", "PAY_NEAR");
        assertThat(count("select count(*) from match_round where case_id=? and closed_at is null", match)).isOne();
        assertThat(count("select count(*) from notification where case_id=?", match)).isEqualTo(4);
    }

    /** 원장 알림이 먼저 저장된 다음 강사 알림이 실패해도 어느 쪽에도 흔적이 남지 않는다. */
    @Test
    void failureOfSecondRecipientRollsBackEverything() {
        db.execute("alter table notification add constraint test_reject_notice check (recipient_id <> '" + teacher + "')");
        try {
            assertThatThrownBy(() -> batch.fill(job)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(selected()).isEmpty();
            assertThat(count("select count(*) from notification where recipient_id=?", owner.id())).isZero();
        } finally {
            db.execute("alter table notification drop constraint test_reject_notice");
        }
        assertThat(batch.fill(job)).isOne();
    }

    /** 두 개의 실행이 같은 후보를 이미 읽은 상태에서도 실제 추천은 한 번만 생성한다. */
    @Test
    void concurrentWritersRecheckUnderTheProfileLock() throws Exception {
        var candidate = selection.page(job, null, 10).candidates().getFirst();
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> { start.await(5, TimeUnit.SECONDS); return writer.save(candidate, 5); });
            var b = workers.submit(() -> { start.await(5, TimeUnit.SECONDS); return writer.save(candidate, 5); });
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(count("select count(*) from match_round where case_id=?", caseId())).isOne();
    }

    /** 정기 실행 잠금은 다른 연결의 실행만 건너뛰게 하고 커밋 시 해제된다. */
    @Test
    void sweepLockIsSharedAcrossConnections() {
        try (var other = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(status -> {
                assertThat(matches.tryStartSweep()).isTrue();
                var next = other.submit(batch::sweep);
                assertThat(next).succeedsWithin(10, TimeUnit.SECONDS).isEqualTo(0);
            });
        }
        assertThat(batch.sweep()).isOne();
    }

    /** 학원 제외 시 같은 트랜잭션으로 종료하며 해제한 후에도 자동 복원하지 않는다. */
    @Test
    void exclusionClosesOpenRoundAndPreventsStaleCreation() {
        var candidate = selection.page(job, null, 10).candidates().getFirst();
        assertThat(batch.fill(job)).isOne();
        var id = caseId();
        var entry = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(count("select count(*) from match_round where case_id=? and outcome='NOT_MATCHED'", id)).isOne();
        assertThat(count("select count(*) from progress_event where case_id=? and visibility='OPERATOR_ONLY'", id)).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='MATCH_ENDED'", id)).isOne();
        assertThat(writer.save(candidate, 5)).isFalse();
        profiles.remove(instructor(), entry.id());
        assertThat(batch.fill(job)).isZero();
    }

    /** 학원이 연락처를 바꿔 제외 목록과 일치하면 재검사한다. */
    @Test
    void rechecksExclusionsWhenAcademyContactChanges() {
        profiles.exclude(instructor(), "다른학원", "4719000000", "0543334444");
        assertThat(batch.fill(job)).isOne();
        academies.edit(owner, academy, 0L, new AcademyDetails(null, "은하미술학원", "4719010100",
                null, "054-333-4444", null, null, null), false);
        assertThat(count("select count(*) from match_round where case_id=? and closed_at is not null", caseId())).isOne();
    }

    /** 마감이나 차단 등이 최초 조회 뒤에 생기면 후보 한 건을 건너뛴다. */
    @Test
    void eligibilityChangesBeforeSave() {
        var candidate = selection.page(job, null, 10).candidates().getFirst();
        var block = profiles.exclude(instructor(), "은하미술학원", "4719000000", null);
        assertThat(writer.save(candidate, 5)).isFalse();
        profiles.remove(instructor(), block.id());
        db.update("update job_request set closes_at=now() where id=?", job);
        assertThat(writer.save(candidate, 5)).isFalse();
        assertThat(selected()).isEmpty();
    }

    /** 이번 공고의 매칭만 살핀다. */
    private List<UUID> selected() {
        return db.queryForList("select instructor_id from match_case where job_request_id=?", UUID.class, job);
    }

    /** 최초 매칭 식별자를 가져온다. */
    private UUID caseId() {
        return db.queryForObject("select id from match_case where job_request_id=?", UUID.class, job);
    }

    /** 매칭·수신자 한 건의 관련 행 수를 확인한다. */
    private int count(String query, UUID id) {
        return db.queryForObject(query, Integer.class, id);
    }
}
