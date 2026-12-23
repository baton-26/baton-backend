package baton.batonback.matching;

import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 실제 PostgreSQL에서 모듈별 자격 조회와 조건 대조가 함께 적용되는지 확인한다. */
class CandidateSelectionTests extends RecommendationSupport {

    /** 학원 검수와 구인·구직 상태, 마감 시각은 모두 추천보다 먼저 검사한다. */
    @Test
    void requiresApprovedSearchingAndOpenBeforeDeadline() {
        assertThat(selection.page(job, null, 10).candidates()).singleElement()
                .satisfies(c -> assertThat(c.comparison().grade()).contains(Grade.EXACT));
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        assertThat(selected()).isFalse();
        db.update("update academy set verification_status='APPROVED' where id=?", academy);
        db.update("update instructor_profile set search_status='PAUSED' where account_id=?", teacher);
        assertThat(selected()).isFalse();
        db.update("update instructor_profile set search_status='SEARCHING' where account_id=?", teacher);
        db.update("update job_request set status='PAUSED' where id=?", job);
        assertThat(selected()).isFalse();
        db.update("update job_request set status='OPEN', closes_at=now() where id=?", job);
        assertThat(selected()).isFalse();
    }

    /** 모두 탈락한 페이지에서도 마지막 검사 위치를 이용해 다음 후보를 찾을 수 있다. */
    @Test
    void keepsCursorWhenAllCandidatesOnAPageAreFiltered() {
        searching(31000L);
        var first = selection.page(job, null, 1);
        var filtered = first.candidates().getFirst().instructor().id();
        db.update("update account set status='SUSPENDED' where id=?", filtered);
        var again = selection.page(job, null, 1);
        assertThat(again.candidates()).isEmpty();
        assertThat(again.next()).isEqualTo(filtered);
        assertThat(selection.page(job, again.next(), 1).candidates()).hasSize(1);
    }

    /** 학원 이름과 시군구가 같거나 번호만 같아도 제외한다. */
    @Test
    void excludesByDistrictAndNormalizedNameOrPhone() {
        var entry = profiles.exclude(instructor(), "은하 미술", "4719000000", null);
        assertThat(selected()).isFalse();
        profiles.remove(instructor(), entry.id());
        assertThat(selected()).isTrue();
        profiles.exclude(instructor(), "다른이름", "4719000000", "0541112222");
        assertThat(selected()).isFalse();
    }

    /** 양방향 차단, 정지 기록의 기간과 조기 해제, 계정 상태를 각각 확인한다. */
    @Test
    void checksBothSidesAndActiveSanctions() {
        block(owner.id(), teacher);
        block(teacher, owner.id());
        var sanction = UUID.randomUUID();
        db.update("""
                insert into account_sanction (id, account_id, decided_by, kind, reason, starts_at)
                values (?, ?, ?, 'SUSPENSION', '테스트', now())
                """, sanction, owner.id(), member("OPERATOR"));
        assertThat(selected()).isFalse();
        db.update("update account_sanction set ends_at=now() where id=?", sanction);
        assertThat(selected()).isTrue();
        db.update("update account_sanction set account_id=?, ends_at=null where id=?", teacher, sanction);
        assertThat(selected()).isFalse();
        db.update("update account_sanction set revoked_at=now() where id=?", sanction);
        assertThat(selected()).isTrue();
        db.update("update account set status='WITHDRAWN' where id=?", teacher);
        assertThat(selected()).isFalse();
    }

    /** 대기 면제 후에도 차단, 진행 중 중복과 최종 결과를 우회할 수 없다. */
    @Test
    void rechecksEvenWhenImportantConditionsChange() {
        db.update("""
                insert into match_case (id, job_request_id, instructor_id, owner_id, match_no, source, state,
                    created_at, updated_at) values (?, ?, ?, ?, 100001, 'SERVER', 'RESPONDING', now(), now())
                """, UUID.randomUUID(), job, teacher, owner.id());
        assertThat(selected()).isFalse();
        db.update("""
                update match_case set state='CLOSED', close_reason='NOT_MATCHED', closed_at=now()
                where job_request_id=?
                """, job);
        assertThat(selected()).isFalse();
        db.update("update job_request set condition_changed_at=now(), condition_version=condition_version+1 where id=?", job);
        assertThat(selected()).isTrue();
        block(teacher, owner.id());
        db.update("update match_case set close_reason='HIRED' where job_request_id=?", job);
        assertThat(selected()).isFalse();
    }

    /** 저장 전에는 선별 이후 바뀐 조건 버전을 그대로 추천하지 않는다. */
    @Test
    void staleCandidateIsSkipped() {
        var candidate = selection.page(job, null, 10).candidates().getFirst();
        db.update("update instructor_profile set condition_version=condition_version+1 where account_id=?", teacher);
        tx.executeWithoutResult(status -> assertThat(selection.recheck(candidate)).isEmpty());
    }

    /** 해당 공고와 강사의 조합만 확인한다. */
    private boolean selected() {
        return selection.page(job, null, 10).candidates().stream().anyMatch(c -> c.instructor().id().equals(teacher));
    }

    /** 차단과 해제의 효력을 양쪽 방향에서 재사용한다. */
    private void block(UUID from, UUID to) {
        var id = UUID.randomUUID();
        db.update("insert into account_block (id, blocker_id, blocked_id, started_at) values (?, ?, ?, now())",
                id, from, to);
        assertThat(selected()).isFalse();
        db.update("update account_block set ended_at=now() where id=?", id);
        assertThat(selected()).isTrue();
    }
}
