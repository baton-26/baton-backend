package baton.batonback.matching;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 공개 동의 종료 후 과거 알림을 열어도 연락처가 보이지 않는지 확인한다. */
class NotificationDisclosureTests extends DisclosureSupport {

    /** 알림 수신 자격과 상대방 정보를 지금 열람할 수 있는 자격을 구분한다. */
    @Test
    void readingOldNoticeCannotReopenAccess() throws Exception {
        agreed();
        UUID notice = db.queryForObject("""
                select id from notification where recipient_id=? and case_id=? and kind='DISCLOSURE_READY'
                """, UUID.class, owner.id(), id);
        read(owner.id(), "/counterpart").andExpect(status().isOk());
        edit(teacher, 2, "010-0000-0003").andExpect(status().isOk());

        var result = mvc.perform(post("/api/v1/notifications/{id}/read", notice)
                        .header("Authorization", bearer(owner.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.destination.screen").value("DISCLOSURE"))
                .andExpect(jsonPath("$.destination.resourceId").value(id.toString()))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result).doesNotContain(NAME, PHONE, "01000000003", ADDRESS, VENUE, teacher.toString());
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        assertThat(active()).isOne();
    }
}
