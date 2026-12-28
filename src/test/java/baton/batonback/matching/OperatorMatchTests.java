package baton.batonback.matching;

import baton.batonback.matching.application.query.OperatorMatchViews;
import baton.batonback.matching.application.query.OperatorMatchViews.Filter;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 운영자 조회가 실제 면접 기록 API와 같은 대상을 가리키는지 확인한다. */
class OperatorMatchTests extends HiringSupport {

    private static final String PATH = "/api/v1/admin/matches";
    @Autowired private OperatorMatchViews views;
    private UUID operator;
    private String token;

    /** 테스트 데이터베이스에서 운영자 권한으로 로그인한다. */
    @BeforeEach
    void loginOperator() {
        operator = member("OPERATOR");
        token = bearer(operator);
    }

    /** 실제 PostgreSQL에서 정각과 직전 1마이크로초를 같은 기준으로 비교한다. */
    @Test
    void flagsOnlyCurrentSchedulingActionsAtTwentyFourHours() throws Exception {
        var since = detailTime();
        var boundary = since.plus(24, ChronoUnit.HOURS);
        assertThat(delayedAt(boundary.minus(1, ChronoUnit.MICROS))).isFalse();
        assertThat(delayedAt(boundary)).isTrue();
        ageSchedule();
        request("?jobRequestId=" + job + "&delayed=true&stage=SCHEDULING")
                .andExpect(jsonPath("$.items[0].id").value(id.toString()));
        proposals.propose(owner, id, 1, times, VENUE);
        request("/" + id).andExpect(jsonPath("$.summary.delayed").value(false))
                .andExpect(jsonPath("$.slots.length()").value(3));
        ageSchedule();
        decisions.requestOthers(instructor(), id, 1);
        request("/" + id).andExpect(jsonPath("$.summary.scheduleVersion").value(2))
                .andExpect(jsonPath("$.summary.delayed").value(false)).andExpect(jsonPath("$.slots").isEmpty());
        var slot = proposals.propose(owner, id, 2, times, VENUE).slotIds().getFirst();
        ageSchedule();
        decisions.select(instructor(), id, 2, slot);
        request("/" + id).andExpect(jsonPath("$.summary.delayed").value(false))
                .andExpect(jsonPath("$.summary.slotId").isEmpty());
        decisions.confirm(owner, id, 2, slot);
        ageSchedule();
        request("/" + id).andExpect(jsonPath("$.summary.waitingSince").isEmpty())
                .andExpect(jsonPath("$.summary.delayed").value(false));
        changes.cancel(owner, id, new Seen(2, "CONFIRMED", slot));
        request("/" + id).andExpect(jsonPath("$.summary.stage").value("CLOSED"))
                .andExpect(jsonPath("$.summary.delayed").value(false))
                .andExpect(jsonPath("$.summary.canRecordAttendance").value(false));
    }

    /** 이미 열어 둔 화면에서 지난 회차나 다른 후보로 기록하면 기존 API가 거절한다. */
    @Test
    void referencesTheExactConfirmedSlotAndProtectsStaleWrites() throws Exception {
        var old = confirmInterview();
        changes.reschedule(owner, id, new Seen(1, "CONFIRMED", old));
        var slot = proposals.propose(owner, id, 2, times, VENUE).slotIds().getFirst();
        decisions.select(instructor(), id, 2, slot);
        decisions.confirm(owner, id, 2, slot);
        request("/" + id).andExpect(jsonPath("$.summary.recording").value("BEFORE_END"));
        expireAll();
        request("?jobRequestId=" + job + "&past=true").andExpect(jsonPath("$.items[0].slotId").value(slot.toString()))
                .andExpect(jsonPath("$.items[0].scheduleVersion").value(2))
                .andExpect(jsonPath("$.items[0].canRecordAttendance").value(true));
        record(1, old).andExpect(status().isConflict());
        record(2, old).andExpect(status().isConflict());
        record(2, slot).andExpect(status().isOk());
        request("/" + id).andExpect(jsonPath("$.summary.canRecordAttendance").value(false))
                .andExpect(jsonPath("$.summary.canReportHiring").value(true))
                .andExpect(jsonPath("$.summary.recording").value("HIRING"));
    }

    /** 미진행으로 다음 회차가 열리면 이전 확정 후보나 지연 상태를 보여 주지 않는다. */
    @Test
    void resetsAfterNotHeldAndReschedule() throws Exception {
        var slot = confirmInterview();
        ageSchedule();
        expireAll();
        attendance.record(owner, id, new Attendance(1, slot, Attendance.Status.NOT_HELD,
                Attendance.Reason.NO_SHOW, Attendance.Next.RESCHEDULE));
        request("/" + id).andExpect(jsonPath("$.summary.delayed").value(false))
                .andExpect(jsonPath("$.summary.scheduleVersion").value(2))
                .andExpect(jsonPath("$.summary.past").value(false))
                .andExpect(jsonPath("$.summary.slotId").isEmpty());
    }

    /** 표시 번호와 권한을 검사하고 장소·계정·처리 이력 원문을 숨긴다. */
    @Test
    void searchesByBothNumbersWithoutExposingParties() throws Exception {
        confirmed();
        var number = db.queryForObject("select match_no from match_case where id=?", Integer.class, id);
        var publicNo = db.queryForObject("select public_no from job_request where id=?", Integer.class, job);
        request("?matchNo=" + number + "&publicNo=" + publicNo).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].publicNo").value(publicNo))
                .andExpect(jsonPath("$.items[0].id").value(id.toString()));
        request("?matchNo=" + number + "&stage=RESPONDING").andExpect(jsonPath("$.items").isEmpty());
        request("?jobRequestId=" + UUID.randomUUID() + "&publicNo=" + publicNo).andExpect(jsonPath("$.items").isEmpty());
        var detail = request("/" + id).andExpect(jsonPath("$.history").isNotEmpty())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(detail).doesNotContain(ADDRESS, VENUE, NAME, PHONE, "details", "actorId", "snapshot",
                owner.id().toString(), teacher.toString(), academy.toString());
        assertThat(count("select count(*) from audit_event where target_type='MATCH_CASE' and target_id=?")).isOne();
        request("?matchNo=12").andExpect(status().isBadRequest());
        request("/" + UUID.randomUUID()).andExpect(status().isNotFound());
        mvc.perform(get(PATH).header("Authorization", bearer(owner.id()))).andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/" + id).header("Authorization", bearer(teacher))).andExpect(status().isForbidden());
    }

    /** 같은 공고의 대기 중 추천과 조율 중인 면접을 두 페이지에서 한 번씩만 조회한다. */
    @Test
    void pagesCurrentMatchesWithoutLosingRespondingRows() throws Exception {
        var other = searching(29000);
        assertThat(batch.fill(job)).isOne();
        var pending = db.queryForObject("select id from match_case where job_request_id=? and instructor_id=?",
                UUID.class, job, other);
        var path = "?jobRequestId=" + job + "&size=1";
        var page = request(path).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var cursor = json.readTree(page).get("nextCursor").asString();
        assertThat(cursor).isIn(id.toString(), pending.toString());
        var next = cursor.equals(id.toString()) ? pending : id;
        request(path + "&cursor=" + cursor).andExpect(jsonPath("$.items[0].id").value(next.toString()))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
        request(path + "&stage=RESPONDING").andExpect(jsonPath("$.items[0].id").value(pending.toString()))
                .andExpect(jsonPath("$.items[0].scheduleVersion").isEmpty())
                .andExpect(jsonPath("$.items[0].canRecordAttendance").value(false));
    }

    /** 매칭이 성사된 PostgreSQL의 시간 정밀도를 그대로 쓴다. */
    private Instant detailTime() {
        return views.find(new Filter(id, null, null, null, null, null, null, Instant.now(), Instant.EPOCH), 1)
                .getFirst().waitingSince();
    }

    /** 노출되는 지연 표시와 필터를 함께 확인한다. */
    private boolean delayedAt(Instant now) {
        return views.find(new Filter(id, null, null, null, true, null, null, now, now.minus(24, ChronoUnit.HOURS)), 1)
                .stream().anyMatch(OperatorMatchViews.Row::delayed);
    }

    /** 테스트용 매칭의 이력만 과거로 옮긴다. */
    private void ageSchedule() {
        db.update("update progress_event set occurred_at=occurred_at-interval '2 days' where case_id=?", id);
    }

    /** 운영자 인증을 통해 저장 경로까지 검증한다. */
    private ResultActions record(int version, UUID slot) throws Exception {
        return admin(operator, "attendance", """
                {"scheduleVersion":%d,"slotId":"%s","status":"HELD"}
                """.formatted(version, slot));
    }

    /** 매칭 검색과 상세를 같은 운영자 계정으로 호출한다. */
    private ResultActions request(String suffix) throws Exception {
        return mvc.perform(get(PATH + suffix).header("Authorization", token));
    }
}
