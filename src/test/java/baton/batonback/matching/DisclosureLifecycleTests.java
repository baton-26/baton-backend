package baton.batonback.matching;

import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.matching.domain.matchcase.Disclosure.Preview;
import baton.batonback.shared.BusinessException;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 일정·장소·자격·개인정보 변경의 서로 다른 동의 종료 규칙을 검사한다. */
class DisclosureLifecycleTests extends DisclosureSupport {

    /** 원장이 장소를 바꾸면 이전 미리보기는 사용할 수 없고 새 주소는 강사에게 전송하지 않는다. */
    @Test
    void venueChangeInvalidatesOnlyPendingPreview() throws Exception {
        var seen = confirmed();
        var old = preview(owner);
        var other = preview(instructor());
        changeVenue(teacher, old, "새 장소").andExpect(status().isForbidden());
        changeVenue(owner.id(), old, "새 장소").andExpect(status().isOk())
                .andExpect(jsonPath("$.own.venue").value("새 장소"))
                .andExpect(jsonPath("$.preview.venueVersion").value(1));
        agree(owner.id(), old).andExpect(status().isConflict());
        changeVenue(owner.id(), old, "늦게 도착한 변경").andExpect(status().isConflict());
        assertThat(disclosure.consent(instructor(), id, other).bothConsented()).isFalse();
        var current = preview(owner);
        assertThat(disclosure.consent(owner, id, current).bothConsented()).isTrue();
        changeVenue(owner.id(), current, "새 장소").andExpect(status().isOk());
        changeVenue(owner.id(), current, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.own.venue").value(ADDRESS))
                .andExpect(jsonPath("$.preview.scheduleVersion").value(seen.version()))
                .andExpect(jsonPath("$.status.bothConsented").value(true));
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='INTERVIEW_PLACE_CHANGED'",
                UUID.class, id)).containsExactly(teacher, teacher);
        assertThat(count("select count(*) from audit_event where target_id=? and action='CHANGE_VENUE'")).isEqualTo(2);
        assertThat(active()).isEqualTo(2);
        expireAll();
        changeVenue(owner.id(), preview(owner), VENUE).andExpect(status().isConflict());
    }

    /** 개인정보가 달라지면 그 정보를 내보내는 회원만 다시 동의해야 한다. */
    @Test
    void renewsOnlyTheAffectedSide() throws Exception {
        agreed();
        var before = disclosure.status(instructor(), id);
        var oldTeacher = preview(instructor());
        db.update("update account set phone_verified_at=now() where id=?", teacher);
        edit(teacher, 2, "010-0000-0003").andExpect(status().isOk()).andExpect(jsonPath("$.infoVersion").value(3));
        assertThat(db.queryForObject("select phone_verified_at is null from account where id=?",
                Boolean.class, teacher)).isTrue();
        assertThat(active()).isOne();
        assertThat(disclosure.status(owner, id).myConsent()).isTrue();
        assertThat(disclosure.status(owner, id).bothConsented()).isFalse();
        agree(teacher, oldTeacher).andExpect(status().isConflict());
        agree(teacher, preview(instructor())).andExpect(status().isOk()).andExpect(jsonPath("$.bothConsented").value(true));
        var oldOwner = preview(owner);
        var academyInfo = academies.get(owner, academy);
        academies.edit(owner, academy, academyInfo.rowVersion(), new AcademyDetails(null, "은하미술학원",
                "4719010100", ADDRESS, "054-111-3333", null, null, null), false);
        assertThat(active()).isOne();
        assertThat(disclosure.status(instructor(), id).myConsent()).isTrue();
        assertThat(disclosure.status(owner, id).myConsent()).isFalse();
        agree(owner.id(), oldOwner).andExpect(status().isConflict());
        agree(owner.id(), preview(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.bothConsented").value(true));
        var after = disclosure.status(instructor(), id);
        assertThat(after.disclosureVersion()).isNotEqualTo(before.disclosureVersion());
        assertThat(after.venueRevision()).isEqualTo(before.venueRevision());
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='INFO_CHANGED'")).isEqualTo(2);
        assertThat(endedAudits()).isEqualTo(2);
    }

    /** 승인 복구 뒤에도 과거 동의나 강사의 늦은 중복 제출로 공개를 재개하지 않는다. */
    @Test
    void reverificationEndsBothEvenWhenTeacherDidNotEditContact() throws Exception {
        agreed();
        var old = preview(instructor());
        var info = academies.get(owner, academy);
        academies.edit(owner, academy, info.rowVersion(), new AcademyDetails(null, "은하미술학원",
                "4719010100", "새 소재지", "054-111-2222", "1234567890", "대표자",
                LocalDate.of(2020, 3, 1)), true);
        assertThat(active()).isZero();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='REVERIFICATION'")).isEqualTo(2);
        read(teacher, "").andExpect(status().isNotFound());
        read(teacher, "/status").andExpect(status().isNotFound());
        db.update("update academy set verification_status='APPROVED' where id=?", academy);
        agree(teacher, old).andExpect(status().isConflict());
        assertThat(disclosure.status(instructor(), id).myConsent()).isFalse();
    }

    /** 재조율 뒤 같은 시각을 고르더라도 이전 슬롯과 동의는 사용하지 않는다. */
    @Test
    void newRoundNeedsTwoFreshConsents() throws Exception {
        var seen = agreed();
        var old = preview(owner);
        changes.reschedule(owner, id, seen);
        assertThat(active()).isZero();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='SCHEDULE_CHANGED'")).isEqualTo(2);
        var next = proposals.propose(owner, id, 2, times, VENUE).slotIds().getFirst();
        decisions.select(instructor(), id, 2, next);
        decisions.confirm(owner, id, 2, next);
        agree(owner.id(), old).andExpect(status().isConflict());
        assertThat(disclosure.status(owner, id).bothConsented()).isFalse();
        assertThat(disclosure.consent(owner, id, preview(owner)).bothConsented()).isFalse();
        assertThat(disclosure.consent(instructor(), id, preview(instructor())).bothConsented()).isTrue();
    }

    /** 취소한 면접에서는 양측의 동의와 접근을 함께 종료한다. */
    @Test
    void cancellationEndsBoth() throws Exception {
        changes.cancel(instructor(), id, agreed());
        assertThat(active()).isZero();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='MATCH_CLOSED'")).isEqualTo(2);
        assertThat(endedAudits()).isEqualTo(2);
        read(owner.id(), "").andExpect(status().isNotFound());
    }

    /** 학원 제외는 해제해도 이전 동의가 살아나지 않는다. */
    @Test
    void exclusionBeforeStartEndsBothAndCancels() {
        agreed();
        profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(active()).isZero();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='ACADEMY_EXCLUDED'")).isEqualTo(2);
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
        assertThat(count("select count(*) from notification where case_id=? and kind like '%EXCLUD%'")).isZero();
    }

    /** 시작한 면접에서는 학원 제외로 취소하지 않고 정보 공개만 중지한다. */
    @Test
    void exclusionAfterStartKeepsRecordAndEndsConsent() {
        agreed();
        expireAll();
        var entry = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(active()).isZero();
        assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED'")).isOne();
        assertThatThrownBy(() -> disclosure.status(owner, id)).isInstanceOf(BusinessException.class);
        profiles.remove(instructor(), entry.id());
        assertThat(disclosure.status(owner, id).bothConsented()).isFalse();
    }

    /** 변경한 장소는 원장 응답에서만 확인한다. */
    private ResultActions changeVenue(UUID actor, Preview previous, String venue) throws Exception {
        return mvc.perform(patch("/api/v1/interviews/" + id + "/venue")
                .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON).content("""
                        {"scheduleVersion":%d,"slotId":"%s","venueVersion":%d,"academyInfoVersion":%d,"venue":"%s"}
                        """.formatted(previous.scheduleVersion(), previous.slotId(), previous.venueVersion(),
                        previous.academyInfoVersion(), venue)));
    }

    /** 해당 매칭의 당사자별 종료 기록을 모은다. */
    private int endedAudits() {
        return count("""
                select count(*) from audit_event where action='END_CONSENT'
                and target_id in (select id from disclosure_consent where case_id=?)
                """);
    }
}
