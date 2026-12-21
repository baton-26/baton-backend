package baton.batonback.matching;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 정보 입력, 본인 미리보기와 동의를 구분하고 응답의 금지 필드를 확인한다. */
class DisclosureApiTests extends DisclosureSupport {

    /** 첫 가입의 빈 연락처는 동의할 수 없다. 회원 정보를 채워도 자동 동의되지 않는다. */
    @Test
    void requiresSeparateContactAndConsent() throws Exception {
        confirmInterview();
        mvc.perform(get(CONTACT).header("Authorization", bearer(teacher))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.infoVersion").value(1)).andExpect(jsonPath("$.name").isEmpty());
        read(teacher, "").andExpect(status().isOk()).andExpect(jsonPath("$.complete").value(false));
        var empty = preview(instructor());
        agree(teacher, empty).andExpect(status().isConflict());
        edit(owner.id(), 1, PHONE).andExpect(status().isForbidden());
        edit(teacher, 1, "010-문자-번호").andExpect(status().isBadRequest());
        edit(teacher, 1, "010-0000-0001").andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value(PHONE)).andExpect(jsonPath("$.infoVersion").value(2));
        edit(teacher, 1, PHONE).andExpect(status().isConflict());
        agree(teacher, empty).andExpect(status().isConflict());
        assertThat(active()).isZero();
        var seen = preview(instructor());
        decision(teacher, "disclosure/consent", "{\"agree\":false,\"preview\":" + json.writeValueAsString(seen) + "}")
                .andExpect(status().isBadRequest());
        agree(teacher, seen).andExpect(status().isOk()).andExpect(jsonPath("$.myConsent").value(true))
                .andExpect(jsonPath("$.bothConsented").value(false));
        edit(teacher, 2, "010 0000 0001").andExpect(status().isOk()).andExpect(jsonPath("$.infoVersion").value(2));
        assertThat(active()).isOne();
    }

    /** 양측 동의 후에도 미리보기·상태·감사·알림·조건 사본에서는 상대방 원문을 찾을 수 없다. */
    @Test
    void onlyReturnsMyValuesAndSanitizedEvents() throws Exception {
        confirmed();
        db.update("update account set name='원장본인', phone='01000000002' where id=?", owner.id());
        var mine = read(owner.id(), "").andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.notice").isNotEmpty())
                .andExpect(jsonPath("$.counterpartFields[0]").value("NAME"))
                .andExpect(jsonPath("$.own.academyName").value("은하미술학원"))
                .andExpect(jsonPath("$.own.academyContact").value("054-111-2222"))
                .andExpect(jsonPath("$.own.venue").value(VENUE))
                .andExpect(jsonPath("$.own.phone").doesNotHaveJsonPath())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(mine).doesNotContain(NAME, PHONE, "원장본인", "01000000002", teacher.toString(), academy.toString());
        agree(owner.id(), preview(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.bothConsented").value(false));
        var returned = agree(teacher, preview(instructor())).andExpect(status().isOk())
                .andExpect(jsonPath("$.bothConsented").value(true)).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(returned).size()).isEqualTo(2);
        var theirs = read(teacher, "").andExpect(status().isOk()).andExpect(jsonPath("$.own.name").value(NAME))
                .andExpect(jsonPath("$.own.phone").value(PHONE)).andExpect(jsonPath("$.own.venue").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.own.academyName").doesNotHaveJsonPath())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(theirs).doesNotContain(VENUE, ADDRESS, "은하미술학원", "054-111", "01000000002", owner.id().toString());
        read(owner.id(), "/status").andExpect(status().isOk()).andExpect(jsonPath("$.bothConsented").value(true))
                .andExpect(jsonPath("$.own").doesNotHaveJsonPath());
        assertThat(disclosure.preview(owner, id).toString()).doesNotContain(VENUE, "은하미술학원", "054-111");
        assertThat(disclosure.preview(instructor(), id).toString()).doesNotContain(PHONE, NAME);
        var records = db.queryForList("""
                select row_to_json(d)::text from disclosure_consent d where case_id=?
                union all select row_to_json(n)::text from notification n where case_id=?
                union all select row_to_json(e)::text from progress_event e where case_id=?
                union all select snapshot::text from match_round where case_id=?
                union all select row_to_json(a)::text from audit_event a where target_id=?
                    or target_id in (select id from disclosure_consent where case_id=?)
                """, String.class, id, id, id, id, id, id);
        assertThat(records).isNotEmpty().allSatisfy(row -> assertThat(row)
                .doesNotContain(NAME, PHONE, VENUE, ADDRESS, "은하미술학원", "054-111-2222", "01000000002"));
    }

    /** 다른 사람의 동의·다른 항목·오래된 안내문·이전 후보에 대한 요청을 차단한다. */
    @Test
    void rejectsStaleOrTamperedPreview() throws Exception {
        read(teacher, "").andExpect(status().isConflict());
        confirmed();
        var instructor = preview(instructor());
        agree(owner.id(), instructor).andExpect(status().isConflict());
        var base = "{\"agree\":true,\"preview\":" + json.writeValueAsString(instructor) + "}";
        for (var changed : java.util.List.of(base.replace("NAME", "EMAIL"), base.replace("v1", "v0"),
                base.replace(instructor.slotId().toString(), UUID.randomUUID().toString()),
                base.replace("\"scheduleVersion\":1", "\"scheduleVersion\":2"))) {
            assertThat(changed).isNotEqualTo(base);
            decision(teacher, "disclosure/consent", changed).andExpect(status().isConflict());
        }
        var operator = member("OPERATOR");
        read(operator, "").andExpect(status().isForbidden());
        agree(operator, instructor).andExpect(status().isForbidden());
        agree(member("INSTRUCTOR"), instructor).andExpect(status().isNotFound());
        db.update("update match_case set hiring_outcome='UNDER_REVIEW' where id=?", id);
        agree(teacher, instructor).andExpect(status().isConflict());
        read(owner.id(), "/status").andExpect(status().isConflict());
        assertThat(active()).isZero();
    }

    /** 미리보기와 제출 사이에 차단·제재·재검수 또는 탈퇴가 발생하면 원문 요청도 막는다. */
    @Test
    void checksCurrentEligibilityAtSubmissionAndStatus() throws Exception {
        confirmed();
        var seen = preview(owner);
        var block = UUID.randomUUID();
        db.update("insert into account_block(id,blocker_id,blocked_id,started_at) values (?,?,?,now())",
                block, teacher, owner.id());
        agree(owner.id(), seen).andExpect(status().isNotFound());
        db.update("update account_block set ended_at=now() where id=?", block);
        var sanction = UUID.randomUUID();
        db.update("""
                insert into account_sanction(id,account_id,decided_by,kind,reason,starts_at)
                values (?,?,?,'SUSPENSION','테스트',now())
                """, sanction, teacher, member("OPERATOR"));
        agree(owner.id(), seen).andExpect(status().isNotFound());
        db.update("update account_sanction set ends_at=now() where id=?", sanction);
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        agree(owner.id(), seen).andExpect(status().isNotFound());
        db.update("update academy set verification_status='APPROVED' where id=?", academy);
        db.update("update account set status='WITHDRAWN', withdrawn_at=now() where id=?", teacher);
        read(owner.id(), "/status").andExpect(status().isNotFound());
        agree(owner.id(), seen).andExpect(status().isNotFound());
        assertThat(active()).isZero();
    }
}
