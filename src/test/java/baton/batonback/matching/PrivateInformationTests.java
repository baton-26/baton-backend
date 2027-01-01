package baton.batonback.matching;

import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.shared.BusinessException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 인증과 PostgreSQL을 거쳐 열람 범위와 허용·거부 감사의 커밋을 검증한다. */
class PrivateInformationTests extends DisclosureSupport {

    private static final String PATH = "/counterpart";
    @Autowired private PrivateInformation information;

    /** 동의 전과 제3자에게는 동일하게 숨기고 일반 운영자의 대리 열람도 금지한다. */
    @Test
    void denialIsAuditedOutsideTheFailedTransaction() throws Exception {
        confirmed();
        disclosure.consent(owner, id, preview(owner));
        read(owner.id(), PATH).andExpect(status().isNotFound());
        read(teacher, PATH).andExpect(status().isNotFound());
        disclosure.consent(instructor(), id, preview(instructor()));
        read(member("OWNER"), PATH).andExpect(status().isNotFound());
        read(member("OPERATOR"), PATH).andExpect(status().isForbidden());
        assertThat(audits("DENIED")).isEqualTo(4);
        assertThat(audits("SUCCESS")).isZero();
    }

    /** 한쪽의 응답에 다른 쪽이나 원장 개인 번호가 섞이지 않는다. */
    @Test
    void onlyTheAllowedBundleIsReturned() throws Exception {
        agreed();
        var left = read(owner.id(), PATH).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.name").value(NAME)).andExpect(jsonPath("$.phone").value(PHONE))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(json.readTree(left).propertyNames()).containsExactlyInAnyOrder("name", "phone", "disclosureVersion");
        var right = read(teacher, PATH).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.academyName").value("은하미술학원"))
                .andExpect(jsonPath("$.academyContact").value("054-111-2222")).andExpect(jsonPath("$.venue").value(VENUE))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(json.readTree(right).propertyNames()).containsExactlyInAnyOrder(
                "academyName", "academyContact", "venue", "disclosureVersion", "venueRevision");
        assertThat(audits("SUCCESS")).isEqualTo(2);
        disclosure.relocate(owner, id, 1, preview(owner).slotId(), preview(owner).venueVersion(), 1, "");
        read(teacher, PATH).andExpect(jsonPath("$.venue").value(ADDRESS));
        assertThat(information.read(owner, id).toString()).doesNotContain(NAME, PHONE);
    }

    /** 아직 동의 행이 남아 있어도 차단이나 원본 정보 변경은 즉시 적용한다. */
    @Test
    void rechecksRestrictionsAndVersionsOnEveryRead() throws Exception {
        agreed();
        var block = UUID.randomUUID();
        db.update("insert into account_block(id,blocker_id,blocked_id,started_at) values (?,?,?,now())",
                block, teacher, owner.id());
        read(owner.id(), PATH).andExpect(status().isNotFound());
        read(teacher, PATH).andExpect(status().isNotFound());
        db.update("update account_block set ended_at=now() where id=?", block);
        db.update("update academy set info_version=info_version+1 where id=?", academy);
        read(teacher, PATH).andExpect(status().isNotFound());
        db.update("update academy set verification_status='PENDING' where id=?", academy);
        read(owner.id(), PATH).andExpect(status().isNotFound());
        assertThat(audits("DENIED")).isEqualTo(4);
    }

    /** 이전 회차의 후보와 원문은 재조율 뒤에 사용할 수 없다. */
    @Test
    void changeAndReadAreSerialized() throws Exception {
        var seen = agreed();
        race(() -> {
            try {
                information.read(owner, id);
            } catch (BusinessException hidden) {
                assertThat(hidden.errorCode()).isEqualTo(baton.batonback.shared.CommonErrorCode.RESOURCE_NOT_FOUND);
            }
        }, () -> changes.reschedule(owner, id, seen));
        read(owner.id(), PATH).andExpect(status().isNotFound());
        read(teacher, PATH).andExpect(status().isNotFound());
    }

    /** 결과 대기와 확정 채용에만 열람을 허용하고 불완전한 종료 상태는 숨긴다. */
    @Test
    void finalHireRequiresConfirmation() throws Exception {
        agreed();
        expireAll();
        db.update("""
                update interview set state='CLOSED', held_status='HELD', held_recorded_at=now(), held_recorded_by=?
                where case_id=?
                """, owner.id(), id);
        db.update("update match_case set hiring_outcome='UNDECIDED' where id=?", id);
        read(teacher, PATH).andExpect(status().isOk());
        db.update("update match_case set hiring_outcome='UNDER_REVIEW' where id=?", id);
        read(teacher, PATH).andExpect(status().isNotFound());
        db.update("update match_case set state='CLOSED',closed_at=now(),close_reason='HIRED',hiring_outcome='HIRED' where id=?", id);
        read(teacher, PATH).andExpect(status().isNotFound());
        db.update("update match_case set hiring_confirmed_at=now() where id=?", id);
        read(teacher, PATH).andExpect(status().isOk());
        read(owner.id(), "").andExpect(status().isNotFound());
        db.update("update match_case set close_reason='NOT_HIRED',hiring_outcome='NOT_HIRED' where id=?", id);
        read(owner.id(), PATH).andExpect(status().isNotFound());
    }

    /** 감사 행이 저장되지 않으면 조회 결과도 전달하지 않는다. */
    @Test
    void auditFailureStopsDelivery() {
        agreed();
        db.execute("alter table audit_event add constraint fail_private_read check (target_id <> '" + id
                + "' or action <> 'VIEW_PRIVATE')");
        try {
            assertThatThrownBy(() -> information.read(owner, id)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            db.execute("alter table audit_event drop constraint fail_private_read");
        }
        assertThat(audits("SUCCESS")).isZero();
    }

    /** 이 면접의 열람 감사만 집계한다. */
    private int audits(String result) {
        return db.queryForObject("select count(*) from audit_event where target_id=? and action='VIEW_PRIVATE' and result=?",
                Integer.class, id, result);
    }
}
