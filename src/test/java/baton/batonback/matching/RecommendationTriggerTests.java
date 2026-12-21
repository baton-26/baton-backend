package baton.batonback.matching;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 실제 스프링 이벤트와 작업자를 켜서 커밋 직후 생성되는 추천을 확인한다. */
@TestPropertySource(properties = {"baton.matching.enabled=true", "baton.matching.delay=PT1H"})
class RecommendationTriggerTests extends RecommendationSupport {

    /** 정기 실행보다 먼저 구직 시작과 모집 시작이 각각 동작한다. */
    @Test
    void createsAfterSearchAndRecruitmentCommits() {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isOne());
        open();
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count()).isEqualTo(2));
    }

    /** 본인이 실제로 받은 추천만 센다. */
    private int count() {
        return db.queryForObject("select count(*) from notification where recipient_id=? and kind='NEW_MATCH'",
                Integer.class, teacher);
    }
}
