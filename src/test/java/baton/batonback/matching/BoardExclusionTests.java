package baton.batonback.matching;

import baton.batonback.job.domain.JobEvent.Type;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 익명 게시판과 추천의 학원 제외 정책이 서로 영향을 주지 않아야 한다. */
class BoardExclusionTests extends RecommendationSupport {

    /** 제외를 등록해도 게시판 목록과 상세의 내용이 바뀌거나 제외 여부가 표시되지 않는다. */
    @Test
    void excludingAnAcademyDoesNotIdentifyItsPosting() throws Exception {
        int number = jobs.change(owner, job, 1, Type.BOARD_ON).publicNo();
        var token = bearer(teacher);
        var detail = "/api/v1/public-jobs/" + number;
        var list = "/api/v1/public-jobs?size=1&cursor=" + (number + 1);
        var before = read(token, detail);
        var beforeList = read(token, list);
        assertThat(beforeList).contains(Integer.toString(number));
        profiles.exclude(instructor(), "은하미술", "4719000000", null);
        assertThat(read(token, detail)).isEqualTo(before);
        assertThat(read(token, list)).isEqualTo(beforeList);
    }

    /** 강사 인증으로 조회한 원문을 비교한다. */
    private String read(String token, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
