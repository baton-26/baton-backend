package baton.batonback.matching;

import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 로그인 필터와 실제 DB를 거쳐 면접 화면, 요청 검증과 익명 경계를 확인한다. */
class InterviewApiTests extends InterviewSupport {

    private static final String PATH = "/api/v1/interviews";
    @Autowired private JsonMapper json;
    @Autowired private InterviewQuery query;

    /** 양측 희망 직후에는 후보가 없으며 원장 본인에게만 학원 주소를 보여 준다. */
    @Test
    void startsWithoutCandidatesAndUsesJobAcademyAddress() throws Exception {
        String token = bearer(owner.id());
        for (String auth : List.of(token, bearer(teacher))) {
            read(auth, PATH).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                    .andExpect(jsonPath("$.items[0].state").value("SCHEDULING"))
                    .andExpect(jsonPath("$.items[0].scheduleVersion").value(1))
                    .andExpect(jsonPath("$.items[0].subjects[0]").value("ART"))
                    .andExpect(jsonPath("$.items[0].needsProposal").value(true))
                    .andExpect(jsonPath("$.items[0].slots").isEmpty())
                    .andExpect(jsonPath("$.items[0].venue").doesNotHaveJsonPath());
        }
        read(token, PATH + "/" + id).andExpect(jsonPath("$.venue").value(ADDRESS));
        send(token, body(times)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.scheduleVersion").value(1))
                .andExpect(jsonPath("$.slotIds.length()").value(3));
        assertThat(db.queryForObject("select venue from interview where case_id=?", String.class, id)).isNull();
        read(token, PATH + "/" + id).andExpect(jsonPath("$.venue").value(ADDRESS));
        assertAnonymous(bearer(teacher));
    }

    /** 장소 입력과 후보 순서가 바뀌어도 강사에게는 시간과 공개 가능한 조건만 보인다. */
    @Test
    void hidesCustomVenueAndReplaysInTimeOrder() throws Exception {
        String token = bearer(owner.id());
        var request = Map.of("scheduleVersion", 1, "slots", times.reversed(), "venue", "  " + VENUE);
        String first = send(token, json.writeValueAsString(request)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String replay = send(token, json.writeValueAsString(Map.of("scheduleVersion", 1, "slots", times, "venue", VENUE)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(first);
        read(token, PATH + "/" + id).andExpect(jsonPath("$.venue").value(VENUE));
        assertAnonymous(bearer(teacher));
        assertThat(count("select count(*) from interview_slot where case_id=?")).isEqualTo(3);
        assertThat(count("select count(*) from progress_event where case_id=? and event_type='SLOTS_PROPOSED'")).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='SLOT_SELECT_REQUEST'",
                UUID.class, id)).containsExactly(teacher);
        assertThat(db.queryForObject("select details::text from progress_event where case_id=? and event_type='SLOTS_PROPOSED'",
                String.class, id)).isEqualTo("{\"scheduleVersion\": 1}");
    }

    /** JSON에 필드 자체가 없는지와 민감한 실제 값이 응답에 섞이지 않았는지를 모두 확인한다. */
    private void assertAnonymous(String token) throws Exception {
        String detail = read(token, PATH + "/" + id).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.slots.length()").value(3))
                .andExpect(jsonPath("$.summary.slots[0].startAt").value(start.toString()))
                .andExpect(jsonPath("$.summary.slots[0].available").value(true))
                .andExpect(jsonPath("$.summary.needsProposal").value(false))
                .andExpect(jsonPath("$.instructor.minimumPay").value(29000))
                .andExpect(jsonPath("$.job.workType").value("REGULAR"))
                .andExpect(jsonPath("$.venue").doesNotHaveJsonPath())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String list = read(token, PATH).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(detail + list).doesNotContain("venue", "address", "phone", "academyId", "proposedBy", "ownerId",
                "instructorId", owner.id().toString(), teacher.toString(), academy.toString(), job.toString(),
                "은하미술학원", "054-111-2222", "비공개 소개", VENUE, ADDRESS);
    }

    /** 운영자와 제3자는 보지 못하고 강사는 후보를 생성하지 못한다. */
    @Test
    void checksRoleOwnershipAndCursor() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        read(bearer(member("OPERATOR")), PATH).andExpect(status().isForbidden());
        var outsider = bearer(member("OWNER"));
        read(outsider, PATH).andExpect(jsonPath("$.items").isEmpty());
        read(outsider, PATH + "/" + id).andExpect(status().isNotFound());
        read(bearer(member("INSTRUCTOR")), PATH + "/" + id).andExpect(status().isNotFound());
        send(outsider, body(times)).andExpect(status().isNotFound());
        send(bearer(teacher), body(times)).andExpect(status().isForbidden());
        var token = bearer(owner.id());
        read(token, PATH + "?size=0").andExpect(status().isBadRequest());
        read(token, PATH + "?size=51").andExpect(status().isBadRequest());
        read(token, PATH + "?cursor=" + UUID.randomUUID()).andExpect(status().isBadRequest());
        assertThat(count("select count(*) from interview_slot where case_id=?")).isZero();
    }

    /** 잘못된 후보 수와 순서·중복·겹침·과거·시각 단위를 모두 거부한다. */
    @Test
    void rejectsInvalidSlotsBeforeWriting() throws Exception {
        String token = bearer(owner.id());
        for (var invalid : List.of(body(times.subList(0, 2)), body(List.of(times.getFirst(), times.getFirst(), times.getLast())),
                body(List.of(time(0, 60), time(30, 90), time(120, 150))),
                body(List.of(time(-600, -570), time(30, 90), time(120, 150))),
                body(times).replace(start.toString(), start.plusSeconds(1).toString()),
                body(times).replace(start.toString(), start.plusSeconds(1800).toString()),
                body(times).replace(start.toString(), start.plusSeconds(3600).toString()),
                body(times).replace(start.toString(), start.plusSeconds(900).toString()),
                body(times).replace("Version\":1", "Version\":0"),
                "{\"scheduleVersion\":1,\"slots\":[null,null,null]}")) {
            send(token, invalid).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REQUEST_INVALID"));
        }
        assertThat(count("select count(*) from interview_slot where case_id=?")).isZero();
        assertThat(count("select count(*) from notification where case_id=? and kind='SLOT_SELECT_REQUEST'")).isZero();
    }

    /** 취소된 면접을 건너뛰고 이전 면접이 취소돼도 다음 페이지를 이어서 읽는다. */
    @Test
    void paginatesOnlyVisibleInterviews() throws Exception {
        var second = match(open());
        var newest = match(open());
        var firstPage = query.list(owner, null, 1);
        assertThat(firstPage.items().getFirst().id()).isEqualTo(newest);
        String cursor = firstPage.nextCursor();
        read(bearer(member("OWNER")), PATH + "?cursor=" + cursor).andExpect(status().isBadRequest());
        db.update("update interview set state='CANCELLED' where case_id in (?,?)", newest, second);
        read(bearer(owner.id()), PATH + "?size=1&cursor=" + cursor).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
    }

    /** 재검수 중 양측은 기존 일정을 볼 수 있지만 조율과 정보 공개는 재승인까지 중지한다. */
    @Test
    void showsAnonymousScheduleOnlyDuringReview() throws Exception {
        var slot = proposals.propose(owner, id, 1, times, VENUE).slotIds().getFirst();
        for (var review : List.of("PENDING", "SUPPLEMENT_REQUESTED")) {
            db.update("update academy set verification_status=? where id=?", review, academy);
            for (String token : List.of(bearer(owner.id()), bearer(teacher))) {
                read(token, PATH).andExpect(jsonPath("$.items[0].academyUnderReview").value(true))
                        .andExpect(jsonPath("$.items[0].canCancel").value(true))
                        .andExpect(jsonPath("$.items[0].slots[0].available").value(false));
                read(token, PATH + "/" + id).andExpect(status().isOk())
                        .andExpect(jsonPath("$.summary.academyUnderReview").value(true))
                        .andExpect(jsonPath("$.summary.canReviewDisclosure").value(false))
                        .andExpect(jsonPath("$.summary.needsProposal").value(false))
                        .andExpect(jsonPath("$.summary.slots[0].id").value(slot.toString()))
                        .andExpect(jsonPath("$.venue").doesNotExist())
                        .andExpect(jsonPath("$.job.workType").value("REGULAR"))
                        .andExpect(jsonPath("$.instructor.minimumPay").value(29000))
                        .andExpect(jsonPath("$.conditionChanges").isArray())
                        .andExpect(jsonPath("$.phone").doesNotHaveJsonPath());
            }
            read(bearer(member("INSTRUCTOR")), PATH + "/" + id).andExpect(status().isNotFound());
            send(bearer(owner.id()), body(times)).andExpect(status().isNotFound());
            decision(teacher, "select-slot", choice(1, slot)).andExpect(status().isNotFound());
        }
        db.update("update academy set verification_status='APPROVED' where id=?", academy);
        read(bearer(owner.id()), PATH + "/" + id).andExpect(jsonPath("$.venue").value(VENUE))
                .andExpect(jsonPath("$.summary.academyUnderReview").value(false));
        decision(teacher, "select-slot", choice(1, slot)).andExpect(status().isOk());
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        decision(owner.id(), "confirm", choice(1, slot)).andExpect(status().isNotFound());
    }

    /** 차단·제외·반려가 있으면 재검수 중 일정 조회 예외를 적용하지 않는다. */
    @Test
    void checksCurrentApprovalAndBothDirectionsOfBlocking() throws Exception {
        var token = bearer(owner.id());
        var other = bearer(teacher);
        db.update("update academy set verification_status='REJECTED' where id=?", academy);
        assertHidden(token, other);
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        for (boolean byTeacher : List.of(true, false)) {
            var block = UUID.randomUUID();
            db.update("insert into account_block(id,blocker_id,blocked_id,started_at) values (?,?,?,now())",
                    block, byTeacher ? teacher : owner.id(), byTeacher ? owner.id() : teacher);
            assertHidden(token, other);
            db.update("update account_block set ended_at=now() where id=?", block);
        }
        // 제외 이벤트가 아직 처리되지 않아도 학원의 비교 키와 소재 시군구로 즉시 숨긴다.
        db.update("""
                insert into instructor_excluded_academy(id,instructor_id,academy_name,region_id,name_key,created_at)
                select ?, ?, name, '4719000000', name_key, now() from academy where id=?
                """, UUID.randomUUID(), teacher, academy);
        assertHidden(token, other);
    }

    /** 이용 정지가 끝나면 다시 조회할 수 있고, 비활성 상대는 조회와 제시에서 모두 제외한다. */
    @Test
    void rechecksSuspensionsAndAccountStatus() throws Exception {
        var token = bearer(owner.id());
        var sanction = UUID.randomUUID();
        db.update("""
                insert into account_sanction(id,account_id,decided_by,kind,reason,starts_at)
                values (?,?,?,'SUSPENSION','테스트',now())
                """, sanction, teacher, member("OPERATOR"));
        read(token, PATH + "/" + id).andExpect(status().isNotFound());
        send(token, body(times)).andExpect(status().isNotFound());
        db.update("update account_sanction set ends_at=now() where id=?", sanction);
        read(token, PATH + "/" + id).andExpect(status().isOk());
        db.update("update account set status='SUSPENDED' where id=?", teacher);
        read(token, PATH).andExpect(jsonPath("$.items").isEmpty());
        send(token, body(times)).andExpect(status().isNotFound());
    }

    /** 양쪽의 의사가 모두 확인되기 전에는 당사자도 면접을 만들 수 없다. */
    @Test
    void doesNotCreateInterviewBeforeMutualInterest() throws Exception {
        var next = open();
        assertThat(batch.fill(next)).isOne();
        id = db.queryForObject("select id from match_case where job_request_id=?", UUID.class, next);
        var token = bearer(owner.id());
        read(token, PATH + "/" + id).andExpect(status().isNotFound());
        send(token, body(times)).andExpect(status().isConflict());
        assertThat(count("select count(*) from interview where case_id=?")).isZero();
    }

    /** 제한 이유를 숨기면서 목록·상세와 쓰기에서 같은 정책을 적용한다. */
    private void assertHidden(String ownerToken, String teacherToken) throws Exception {
        for (String token : List.of(ownerToken, teacherToken)) {
            read(token, PATH).andExpect(jsonPath("$.items").isEmpty());
            read(token, PATH + "/" + id).andExpect(status().isNotFound());
        }
        send(ownerToken, body(times)).andExpect(status().isNotFound());
    }

    /** 기본 장소를 사용하는 후보 제시 요청 본문이다. */
    private String body(List<Time> slots) {
        return json.writeValueAsString(Map.of("scheduleVersion", 1, "slots", slots));
    }

    /** 실제 인증 헤더로 본인 면접을 조회한다. */
    private ResultActions read(String token, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", token));
    }

    /** 후보를 공개 API에 제출한다. */
    private ResultActions send(String token, String body) throws Exception {
        return mvc.perform(post(PATH + "/{id}/slots", id).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
