package baton.batonback.matching;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 정기 작업이 돌기 전에 응답의 커밋만으로 빈자리 한 곳이 다음 강사로 채워지는지 확인한다. */
@TestPropertySource(properties = {"baton.matching.enabled=true", "baton.matching.capacity=1",
        "baton.matching.delay=PT1H", "baton.matching.deadline-delay=PT1H"})
class RecommendationReplacementTests extends RecommendationSupport {

    private static final String ROOT = "/api/v1/recommendations";

    /** 늦은 응답은 충돌, 거절은 성공이다. 둘 다 이전 요청을 반복해도 다음 강사의 추천은 유지한다. */
    @ParameterizedTest(name = "기존 추천 종료 사유 = {0}")
    @ValueSource(strings = {"DECLINE", "EXPIRED"})
    void replacementSurvivesReplay(String reason) throws Exception {
        var firstToken = bearer(teacher);
        var ownerToken = bearer(owner.id());
        var first = waitForOffer(firstToken);
        var caseId = UUID.fromString(first.get("id").asString());
        var round = UUID.fromString(first.get("roundId").asString());
        assertThat(offers(ownerToken).get(0).get("id")).isEqualTo(first.get("id"));

        var next = searching(31500);
        var nextToken = bearer(next);
        assertThat(offers(nextToken).isEmpty()).isTrue();
        boolean expired = reason.equals("EXPIRED");
        if (expired) {
            // 기한은 조건 저장 뒤여야 한다. 저장 전으로 옮기면 조건 변경에 의한 재추천이 허용된다.
            assertThat(db.update("""
                    update match_round set sent_at=now()-interval '1 day', expires_at=now()
                    where id=? and closed_at is null
                    """, round)).isOne();
        }
        var body = codec.writeValueAsString(Map.of("roundId", round, "intent", expired ? "WANT" : "DECLINE"));
        respond(firstToken, caseId, body, expired);
        var replacement = waitForOffer(nextToken);
        assertThat(replacement.get("id")).isNotEqualTo(first.get("id"));
        assertThat(replacement.get("roundId")).isNotEqualTo(first.get("roundId"));

        respond(firstToken, caseId, body, expired);
        assertThat(offers(firstToken).isEmpty()).isTrue();
        for (String token : List.of(ownerToken, nextToken)) {
            var current = offers(token);
            assertThat(current.size()).isOne();
            assertThat(current.get(0).get("id")).isEqualTo(replacement.get("id"));
            assertThat(current.get(0).get("roundId")).isEqualTo(replacement.get("roundId"));
        }
        assertThat(db.queryForObject("""
                select count(*) from progress_event where case_id=? and event_type='MATCH_ENDED'
                """, Integer.class, caseId)).isOne();
        assertThat(db.queryForList("""
                select recipient_id from notification where case_id=? and kind='MATCH_ENDED'
                """, UUID.class, caseId)).containsExactlyInAnyOrderElementsOf(
                expired ? List.of(owner.id(), teacher) : List.of(owner.id()));
        assertThat(db.queryForList("""
                select recipient_id from notification where case_id=? and kind='NEW_MATCH'
                """, UUID.class, UUID.fromString(replacement.get("id").asString())))
                .containsExactlyInAnyOrder(owner.id(), next);
    }

    /** 준비된 계정의 실제 인증 헤더로 추천 목록을 읽는다. */
    private JsonNode offers(String token) throws Exception {
        var response = mvc.perform(get(ROOT).header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse();
        return codec.readTree(response.getContentAsByteArray()).get("items");
    }

    /** 최초 추천과 대체 추천 모두 비동기 작업자가 저장한 결과를 기다린다. */
    private JsonNode waitForOffer(String token) {
        var items = await().atMost(10, TimeUnit.SECONDS).until(() -> offers(token), list -> !list.isEmpty());
        assertThat(items.size()).isOne();
        return items.get(0);
    }

    /** 같은 회차에 대한 두 번째 요청도 첫 번째 요청과 같은 결과를 돌려줘야 한다. */
    private void respond(String token, UUID caseId, String body, boolean expired) throws Exception {
        mvc.perform(post(ROOT + "/{id}/respond", caseId).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(expired ? status().isConflict() : status().isOk());
    }
}
