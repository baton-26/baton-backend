package baton.batonback.matching;

import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.matching.domain.matchcase.Disclosure.Preview;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 PostgreSQL에서 동의의 중복·동시 변경·저장 실패까지 검증한다. */
class DisclosureTransactionTests extends DisclosureSupport {

    /** 두 요청의 순서에 관계없이 각자 한 번만 저장하고 마지막 한 번만 공개를 안내한다. */
    @Test
    void simultaneousAgreementAndRetriesProduceOneTransition() throws Exception {
        confirmed();
        var left = preview(owner);
        var right = preview(instructor());
        assertThat(race(() -> disclosure.consent(owner, id, left),
                () -> disclosure.consent(instructor(), id, right))).containsOnly(true);
        assertThat(race(() -> disclosure.consent(owner, id, left),
                () -> disclosure.consent(owner, id, left))).containsOnly(true);
        assertThat(active()).isEqualTo(2);
        assertThat(count("select count(*) from audit_event where target_id=? and action='DISCLOSURE_READY'")).isOne();
        assertThat(count("""
                select count(*) from audit_event where action='AGREE' and target_id in
                    (select id from disclosure_consent where case_id=?)
                """)).isEqualTo(2);
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='DISCLOSURE_READY'",
                UUID.class, id)).containsExactlyInAnyOrder(owner.id(), teacher);
    }

    /** 2개의 동일한 최초 요청이 들어와도 활성 동의는 하나만 생성한다. */
    @Test
    void simultaneousFirstConsentInsertsOnce() throws Exception {
        confirmed();
        var seen = preview(instructor());
        assertThat(race(() -> disclosure.consent(instructor(), id, seen),
                () -> disclosure.consent(instructor(), id, seen))).containsOnly(true);
        assertThat(active()).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='DISCLOSURE_READY'")).isZero();
    }

    /** 동의가 먼저면 재조율에서 종료하고 재조율이 먼저면 지난 동의를 거절한다. */
    @Test
    void rescheduleAlwaysInvalidatesOldConsent() throws Exception {
        var seen = confirmed();
        var old = preview(instructor());
        disclosure.consent(owner, id, preview(owner));
        var results = race(() -> disclosure.consent(instructor(), id, old),
                () -> changes.reschedule(owner, id, seen));
        assertThat(results.getLast()).isTrue();
        assertThat(active()).isZero();
        assertThat(count("select count(*) from interview where case_id=? and schedule_version=2")).isOne();
    }

    /** 취소가 먼저 끝나면 자격을 잃어 상세에서도 사라진다. */
    @Test
    void cancellationNeverLeavesLiveConsent() throws Exception {
        var seen = confirmed();
        var old = preview(owner);
        disclosure.consent(instructor(), id, preview(instructor()));
        var results = race(() -> agreeUnlessAlreadyCancelled(old), () -> changes.cancel(instructor(), id, seen));
        assertThat(results.getLast()).isTrue();
        assertThat(active()).isZero();
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
    }

    /** 취소 커밋 뒤에는 당사자 목록 조회 자체가 404를 돌려줄 수도 있다. */
    private void agreeUnlessAlreadyCancelled(Preview old) {
        try {
            disclosure.consent(owner, id, old);
        } catch (BusinessException failure) {
            if (failure.errorCode() != CommonErrorCode.RESOURCE_NOT_FOUND) throw failure;
        }
    }

    /** 개인정보 갱신과 동의가 겹치면 이전 계정 버전의 유효 동의가 남지 않는다. */
    @Test
    void contactChangeCannotLeaveAnOldActiveConsent() throws Exception {
        confirmed();
        var old = preview(instructor());
        var results = race(() -> disclosure.consent(instructor(), id, old),
                () -> contacts.change(instructor(), 2, NAME, "01000000007"));
        assertThat(results.getLast()).isTrue();
        assertThat(preview(instructor()).accountInfoVersion()).isEqualTo(3);
        assertThat(active()).isZero();
    }

    /** 학원 연락처 변경과 원장의 최초 동의가 겹쳐도 바꾸기 전 값으로 공개하지 않는다. */
    @Test
    void academyEditAndConsentDoNotLeaveAnOldVersion() throws Exception {
        confirmed();
        var seen = preview(owner);
        var school = academies.get(owner, academy);
        var next = new AcademyDetails(null, "은하미술학원", "4719010100", ADDRESS, "054-111-5555", null, null, null);
        var results = race(() -> disclosure.consent(owner, id, seen),
                () -> academies.edit(owner, academy, school.rowVersion(), next, false));
        assertThat(results.getLast()).isTrue();
        assertThat(preview(owner).academyInfoVersion()).isEqualTo(2);
        assertThat(active()).isZero();
    }

    /** 취소 감사가 실패하면 동의와 면접이 모두 원래 상태로 남는다. */
    @Test
    void failedCancellationRestoresAvailability() {
        var seen = agreed();
        db.execute("alter table audit_event add constraint fail_cancel_audit check (target_id <> '" + id
                + "' or action <> 'CANCEL')");
        try {
            assertThatThrownBy(() -> changes.cancel(owner, id, seen)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table audit_event drop constraint fail_cancel_audit");
        }
        assertThat(disclosure.status(owner, id).bothConsented()).isTrue();
        assertThat(active()).isEqualTo(2);
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERVIEW_CANCELLED'")).isZero();
    }

    /** 두 번째 알림에 실패하면 새 동의와 감사 이력, 첫 번째 알림이 전부 롤백된다. */
    @Test
    void rollsBackFailedReadyNotification() {
        confirmed();
        disclosure.consent(owner, id, preview(owner));
        var old = preview(instructor());
        db.execute("alter table notification add constraint fail_ready check (case_id <> '" + id
                + "' or recipient_id <> '" + teacher + "' or kind <> 'DISCLOSURE_READY')");
        try {
            assertThatThrownBy(() -> disclosure.consent(instructor(), id, old))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table notification drop constraint fail_ready");
        }
        assertThat(active()).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind='DISCLOSURE_READY'")).isZero();
        assertThat(count("select count(*) from audit_event where target_id=? and action='DISCLOSURE_READY'")).isZero();
        assertThat(disclosure.consent(instructor(), id, old).bothConsented()).isTrue();
    }

    /** 종료 감사 기록이 실패하면 정보 교체와 동의 종료를 전부 되돌린다. */
    @Test
    void rollsBackContactAndConsentOnFailedAudit() {
        agreed();
        db.execute("alter table audit_event add constraint fail_contact_audit check (actor_id <> '" + teacher
                + "' or action <> 'END_CONSENT')");
        try {
            assertThatThrownBy(() -> contacts.change(instructor(), 2, NAME, "01000000009"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table audit_event drop constraint fail_contact_audit");
        }
        assertThat(contacts.get(instructor()).phone()).isEqualTo(PHONE);
        assertThat(active()).isEqualTo(2);
        assertThat(disclosure.status(owner, id).bothConsented()).isTrue();
    }

    /** DB에서도 다른 면접의 후보, 유효 동의 중복, 사유 없는 종료를 금지한다. */
    @Test
    void databaseRejectsForeignSlotDuplicateAndIncompleteEnd() {
        agreed();
        var other = match(open());
        var slot = proposals.propose(owner, other, 1, times, null).slotIds().getFirst();
        assertThatThrownBy(() -> db.update("update disclosure_consent set slot_id=? where case_id=?", slot, id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
                insert into disclosure_consent (id,case_id,side,slot_id,fields,notice_version,account_info_version,
                    academy_info_version,agreed_at)
                select ?,case_id,side,slot_id,fields,notice_version,account_info_version,academy_info_version,agreed_at
                    from disclosure_consent where case_id=? and side='OWNER'
                """, UUID.randomUUID(), id)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("update disclosure_consent set ended_at=now() where case_id=?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(active()).isEqualTo(2);
    }
}
