package baton.batonback.matching;

import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.safety.application.command.AccountBlocks;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 추천과 면접에서 회원 차단의 범위, 동시성, 정보 비공개를 검증한다. */
class AccountBlockTests extends DisclosureSupport {

    private static final String PATH = "/api/v1/blocks";
    @Autowired private AccountBlocks blocks;
    @Autowired private PrivateInformation information;

    /** 매칭 ID로만 등록하고 타인이 차단 기록을 열거나 해제할 수 없다. */
    @Test
    void anonymousParticipantOnly() throws Exception {
        var body = "{\"caseId\":\"" + id + "\"}";
        mvc.perform(post(PATH).header("Authorization", bearer(member("OWNER")))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
        var token = bearer(teacher);
        mvc.perform(get(PATH + "/preview").param("caseId", id.toString()).header("Authorization", token))
                .andExpect(status().isOk());
        var response = mvc.perform(post(PATH).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var item = blocks.block(instructor(), id);
        assertThat(response).contains(item.blockId().toString()).doesNotContain(owner.id().toString(), teacher.toString());
        var list = mvc.perform(get(PATH).header("Authorization", token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(list).contains(item.blockId().toString()).doesNotContain(owner.id().toString());
        mvc.perform(delete(PATH + "/" + item.blockId()).header("Authorization", bearer(owner.id())))
                .andExpect(status().isNotFound());
        mvc.perform(delete(PATH + "/" + item.blockId()).header("Authorization", token)).andExpect(status().isNoContent());
        blocks.unblock(instructor(), item.blockId());
        assertThat(db.queryForObject("select count(*) from audit_event where target_id=?", Integer.class,
                item.blockId())).isEqualTo(2);
    }

    /** 한 원장의 다른 학원까지 차단하지만 강사의 개별 학원 제외는 해제하지 않는다. */
    @Test
    void bothSchoolsAndBothDirections() {
        var other = academies.create(owner, new AcademyDetails(null, "다른학원", "4719010100",
                null, "054-222-3333", null, null, null)).id();
        db.update("update academy set verification_status='APPROVED' where id=?", other);
        var school = academy;
        academy = other;
        var second = open();
        academy = school;
        try {
            assertThat(batch.fill(second)).isOne();
            var impact = blocks.preview(owner, id);
            assertThat(impact.recommendations()).isOne();
            assertThat(impact.interviews()).isOne();
            var first = blocks.block(owner, id);
            var reverse = blocks.block(instructor(), id);
            assertThat(db.queryForObject("""
                    select count(*) from match_case where owner_id=? and close_reason='RESTRICTED'
                    """, Integer.class, owner.id())).isEqualTo(2);
            assertThat(db.queryForObject("""
                    select count(*) from notification_delivery d join notification n on d.notification_id=n.id
                    join match_case m on m.id=n.case_id where m.job_request_id=? and d.delivery_state='PENDING'
                    """, Integer.class, second)).isZero();
            blocks.unblock(owner, first.blockId());
            assertThat(batch.fill(second)).isZero();
            profiles.exclude(instructor(), "은하미술", "4719000000", null);
            blocks.unblock(instructor(), reverse.blockId());
            assertThat(batch.fill(job)).isZero();
            assertThat(batch.fill(second)).isOne();
            assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
        } finally {
            db.update("update job_request set status='PAUSED' where id=?", second);
        }
    }

    /** 차단 저장이 실패하면 미래 면접과 두 동의, 알림까지 함께 되돌린다. */
    @Test
    void rollbackAndRetry() {
        agreed();
        tx.executeWithoutResult(status -> {
            blocks.block(owner, id);
            assertThat(active()).isZero();
            status.setRollbackOnly();
        });
        assertThat(active()).isEqualTo(2);
        assertThat(blocks.list(owner, null, 10).items()).isEmpty();
        blocks.block(owner, id);
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='BLOCKED'")).isEqualTo(2);
        assertThat(count("select count(*) from notification where case_id=? and kind='INTERVIEW_CANCELLED'")).isOne();
    }

    /** 이미 시작한 면접은 취소할 수 없고 차단을 풀어도 원문 열람은 불가능하다. */
    @Test
    void preservesStartedInterview() throws Exception {
        agreed();
        expireAll();
        assertThat(blocks.preview(instructor(), id).interviews()).isZero();
        var saved = blocks.block(instructor(), id);
        blocks.unblock(instructor(), saved.blockId());
        assertThat(active()).isZero();
        assertThat(count("select count(*) from interview where case_id=? and state='CONFIRMED'")).isOne();
        read(teacher, "/counterpart").andExpect(status().isNotFound());
    }

    /** 추천과 중복 차단이 동시에 시작해도 유효 차단은 한 건이고 활성 추천은 남지 않는다. */
    @Test
    void concurrentBlockAndRecommendation() throws Exception {
        var second = open();
        race(() -> batch.fill(second), () -> blocks.block(instructor(), id));
        race(() -> blocks.block(owner, id), () -> blocks.block(owner, id));
        assertThat(blocks.list(owner, null, 10).items()).hasSize(1);
        assertThat(db.queryForObject("select count(*) from match_case where owner_id=? and state<>'CLOSED'",
                Integer.class, owner.id())).isZero();
    }

    /** 프로필 잠금을 먼저 획득한 쪽만 진행하고 마지막에는 확정 면접을 남기지 않는다. */
    @Test
    void concurrentConfirmation() throws Exception {
        var slot = proposals.propose(owner, id, 1, times, VENUE).slotIds().getFirst();
        decisions.select(instructor(), id, 1, slot);
        race(() -> allowedBeforeBlock(() -> decisions.confirm(owner, id, 1, slot)), () -> blocks.block(instructor(), id));
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
    }

    /** 차단 커밋 이후에는 열람이 차단되고 한쪽의 동의도 남지 않는다. */
    @Test
    void concurrentDisclosure() throws Exception {
        agreed();
        race(() -> allowedBeforeBlock(() -> information.read(owner, id)), () -> blocks.block(instructor(), id));
        assertThat(active()).isZero();
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
    }

    /** 차단이 먼저 커밋된 경우에 한해 비공개 응답을 허용한다. */
    private void allowedBeforeBlock(Runnable action) {
        try {
            action.run();
        } catch (BusinessException denied) {
            assertThat(denied.errorCode()).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
    }
}
