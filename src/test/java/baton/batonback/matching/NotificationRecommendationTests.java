package baton.batonback.matching;

import baton.batonback.matching.application.command.RecommendationBatch;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 추천을 저장한 트랜잭션이 만든 알림을 원장과 강사의 알림함에서 확인한다. */
class NotificationRecommendationTests extends RecommendationSupport {

    @Autowired private RecommendationBatch batch;

    /** 이메일을 받지 않아도 추천은 양쪽 알림함에 각각 한 번 표시된다. */
    @Test
    void showsAnonymousRecommendationToBothRecipients() throws Exception {
        db.update("update account set notify_email=false where id=?", teacher);
        assertThat(batch.fill(job)).isOne();
        for (var member : new java.util.UUID[]{teacher, owner.id()}) {
            var result = mvc.perform(get("/api/v1/notifications?filter=RECOMMENDATION")
                            .header("Authorization", bearer(member)))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].kind").value("NEW_MATCH"))
                    .andExpect(jsonPath("$.items[0].category").value("RECOMMENDATION"))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(result).doesNotContain("은하미술", "054-111-2222", teacher.toString(),
                    owner.id().toString(), academy.toString(), job.toString(), "eventKey");
        }
    }
}
