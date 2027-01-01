package baton.batonback.matching;

import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.matching.domain.matchcase.Hiring.Answer;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.Hiring.Report;
import baton.batonback.safety.application.command.AccountBlocks;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 매칭·동의·면접을 거쳐 상태 조회와 원문이 같은 권한과 정보 버전을 사용하는지 확인한다. */
class DisclosureReadTests extends HiringSupport {

    @Autowired private PrivateInformation information;
    @Autowired private HiringDecisions hiringDecisions;
    @Autowired private AccountBlocks blocks;

    /** 동의 수와 무관하게 반복 상태 조회는 원문이나 감사 기록을 만들지 않는다. */
    @Test
    void pollingIsNotARead() throws Exception {
        confirmed();
        assertUnavailable(owner.id());
        disclosure.consent(owner, id, preview(owner));
        assertThat(state(owner.id()).get("myConsent").asBoolean()).isTrue();
        assertThat(state(teacher).get("myConsent").asBoolean()).isFalse();
        assertUnavailable(teacher);
        read(member("OPERATOR"), "/status").andExpect(status().isForbidden());

        disclosure.consent(instructor(), id, preview(instructor()));
        var open = state(teacher);
        assertThat(open.get("canViewCounterpart").asBoolean()).isTrue();
        assertThat(open.get("viewableUntil").isNull()).isTrue();
        assertThat(state(teacher)).isEqualTo(open);
        assertThat(state(owner.id()).get("disclosureVersion")).isNotEqualTo(open.get("disclosureVersion"));
        assertThat(count("select count(*) from audit_event where target_id=? and action='VIEW_PRIVATE'")).isZero();
        assertVersion(open, counterpart(teacher));
        assertThat(count("select count(*) from audit_event where target_id=? and action='VIEW_PRIVATE'")).isOne();
    }

    /** 면접을 닫아도 결과 대기부터 채용 확정까지 두 당사자만 조회할 수 있다. 신규 동의는 닫혀 있다. */
    @Test
    void resultsRetainExistingReadAccessOnly() throws Exception {
        var saved = agreed();
        var old = preview(owner);
        var before = state(teacher);
        expireAll();
        attendance.record(owner, id, new Attendance(saved.version(), saved.selectedSlotId(),
                Attendance.Status.HELD, null, null));
        read(owner.id(), "").andExpect(status().isNotFound());
        agree(owner.id(), old).andExpect(status().isNotFound());
        assertThat(state(teacher)).isEqualTo(before);
        assertVisibleToBoth(null);
        reports.report(owner, id, new Report(Outcome.UNDECIDED, false, null, null));
        assertVisibleToBoth(null);
        reports.report(owner, id, new Report(Outcome.HIRED, false, null, "최종 결정"));
        assertVisibleToBoth(null);
        hiringDecisions.respond(instructor(), id, Answer.CONFIRM);
        var until = hiring.detail(owner, id).summary().confirmedAt().plus(Duration.ofDays(7));
        assertVisibleToBoth(until);
        assertThat(state(teacher).get("disclosureVersion")).isEqualTo(before.get("disclosureVersion"));
        assertThat(active()).isEqualTo(2);
        read(member("INSTRUCTOR"), "/status").andExpect(status().isNotFound());
        read(member("OPERATOR"), "/status").andExpect(status().isForbidden());
    }

    /** 미채용으로 끝나면 결과 화면에서 상태만 확인할 수 있다. */
    @Test
    void rejectedResultHidesBothSides() throws Exception {
        held();
        reports.report(owner, id, new Report(Outcome.NOT_HIRED, false, null, null));
        assertHiddenFromBoth();
    }

    /** 이의 처리 중에는 기존 동의나 확인 기한을 사용해 열람할 수 없다. */
    @Test
    void disputeRevokesBothSides() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        hiringDecisions.respond(instructor(), id, Answer.DISPUTE);
        assertHiddenFromBoth();
    }

    /** 차단 중에는 상태도 숨기고 차단 해제 뒤에는 새 동의 없이 다시 열리지 않는다. */
    @Test
    void unblockDoesNotRestoreAccessAfterInterview() throws Exception {
        held();
        var block = blocks.block(instructor(), id);
        read(owner.id(), "/status").andExpect(status().isNotFound());
        read(teacher, "/status").andExpect(status().isNotFound());
        blocks.unblock(instructor(), block.blockId());
        assertHiddenFromBoth();
    }

    /** 동의가 남아도 상대방에게 필요한 원문 일부가 없으면 해당 방향의 열람만 거부한다. */
    @Test
    void missingFieldDoesNotBecomeAReadPermission() throws Exception {
        agreed();
        db.update("update account set phone=null where id=?", teacher);
        assertThat(state(owner.id()).get("bothConsented").asBoolean()).isTrue();
        assertUnavailable(owner.id());
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        assertVersion(state(teacher), counterpart(teacher));
    }

    /** 같은 장소 저장은 변화가 없고 장소를 바꿔도 원장이 보던 강사 정보는 그대로다. */
    @Test
    void onlyInstructorSeesVenueChanges() throws Exception {
        agreed();
        var ownerState = state(owner.id());
        var original = counterpart(teacher);
        var first = state(teacher);
        assertVersion(first, original);
        assertThat(first.get("venueRevision").asString()).isNotBlank();
        assertThat(ownerState.get("venueRevision").isNull()).isTrue();
        moveTo("  " + VENUE + "  ");
        assertThat(state(teacher)).isEqualTo(first);
        assertThat(notices("INTERVIEW_PLACE_CHANGED")).isZero();

        moveTo("");
        var next = state(teacher);
        assertThat(next.get("venueRevision")).isNotEqualTo(first.get("venueRevision"));
        assertThat(next.get("disclosureVersion")).isNotEqualTo(first.get("disclosureVersion"));
        assertThat(next.get("bothConsented").asBoolean()).isTrue();
        assertThat(state(owner.id())).isEqualTo(ownerState);
        var latest = counterpart(teacher);
        assertVersion(next, latest);
        assertThat(latest.get("venue").asString()).isEqualTo(ADDRESS);
        assertThat(original.get("venue").asString()).isEqualTo(VENUE);
        assertThat(notices("INTERVIEW_PLACE_CHANGED")).isOne();
        assertThat(active()).isEqualTo(2);
        assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED' and schedule_version=1"))
                .isOne();
    }

    /** 열람과 장소 저장 중 어느 쪽이 먼저여도 원문과 버전은 반드시 같은 시점의 쌍이다. */
    @Test
    void concurrentRelocationCannotMixContentAndVersion() throws Exception {
        agreed();
        var before = (PrivateInformation.School) information.read(instructor(), id);
        var observed = new AtomicReference<PrivateInformation.Information>();
        assertThat(race(() -> observed.set(information.read(instructor(), id)), () -> moveTo("변경 장소")))
                .containsOnly(true);
        var after = (PrivateInformation.School) information.read(instructor(), id);
        assertThat(before.disclosureVersion()).isNotEqualTo(after.disclosureVersion());
        assertThat(before.venueRevision()).isNotEqualTo(after.venueRevision());
        assertThat(observed.get()).isIn(before, after);
        assertThat(after.venue()).isEqualTo("변경 장소");
        assertThat(state(teacher).get("disclosureVersion").asString()).isEqualTo(after.disclosureVersion());
    }

    /** 원장의 최신 미리보기에서 받은 버전으로만 변경한다. */
    private void moveTo(String venue) {
        var seen = preview(owner);
        disclosure.relocate(owner, id, seen.scheduleVersion(), seen.slotId(), seen.venueVersion(),
                seen.academyInfoVersion(), venue);
    }

    /** 원문과 내부 번호가 상태 API에 섞이면 필드 목록 검증에서 실패한다. */
    private JsonNode state(UUID user) throws Exception {
        var result = read(user, "/status").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
        var body = json.readTree(result.getResponse().getContentAsByteArray());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("myConsent", "bothConsented",
                "canViewCounterpart", "viewableUntil", "disclosureVersion", "venueRevision");
        assertThat(body.toString()).doesNotContain(NAME, PHONE, ADDRESS, VENUE, teacher.toString(), academy.toString());
        return body;
    }

    /** 사용자가 별도 요청했을 때만 실제 원문을 받는다. */
    private JsonNode counterpart(UUID user) throws Exception {
        return json.readTree(read(user, "/counterpart").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse().getContentAsByteArray());
    }

    /** 원장의 원문에는 강사용 변경 식별 값이 없으며 양쪽의 공개 버전은 각 상태와 일치한다. */
    private void assertVersion(JsonNode state, JsonNode content) {
        assertThat(state.get("canViewCounterpart").asBoolean()).isTrue();
        assertThat(content.get("disclosureVersion").asString()).isNotBlank();
        assertThat(state.get("disclosureVersion")).isEqualTo(content.get("disclosureVersion"));
        if (content.has("venue")) assertThat(state.get("venueRevision")).isEqualTo(content.get("venueRevision"));
        else assertThat(content.has("venueRevision")).isFalse();
    }

    /** 결과 확정 전에는 특정 시각을 만들어 내지 않는다. */
    private void assertVisibleToBoth(Instant until) throws Exception {
        for (var actor : List.of(owner.id(), teacher)) {
            var status = state(actor);
            assertVersion(status, counterpart(actor));
            var deadline = status.get("viewableUntil");
            if (until == null) assertThat(deadline.isNull()).isTrue();
            else assertThat(Instant.parse(deadline.asString())).isEqualTo(until);
        }
    }

    /** 불허 상태는 원문을 읽지 않고 검사한다. */
    private void assertUnavailable(UUID user) throws Exception {
        var status = state(user);
        assertThat(status.get("canViewCounterpart").asBoolean()).isFalse();
        assertThat(status.get("disclosureVersion").isNull()).isTrue();
        assertThat(status.get("venueRevision").isNull()).isTrue();
        assertThat(status.get("viewableUntil").isNull()).isTrue();
    }

    /** 결과 접근은 유지하더라도 원문은 양측 모두에게 숨긴다. */
    private void assertHiddenFromBoth() throws Exception {
        for (var actor : List.of(owner.id(), teacher)) {
            assertUnavailable(actor);
            read(actor, "/counterpart").andExpect(status().isNotFound());
        }
    }
}
