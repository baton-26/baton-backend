package baton.batonback.job;

import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.job.domain.JobEvent.Type;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 게시판의 익명 응답, 선택적 로그인 및 공개 상태를 실제 필터와 PostgreSQL에서 확인한다. */
class BoardApiTests extends RecruitmentSupport {

    private static final String BOARD = "/api/v1/public-jobs";

    /** 실제 모집 시작과 공개 설정을 거친다. */
    private int publish(UUID job) {
        jobs.change(owner, job, 0, Type.OPENED);
        return jobs.change(owner, job, 1, Type.BOARD_ON).publicNo();
    }

    /** 본문 전체에 주소, 내부 식별자와 원장 작성 문구가 없는지 확인한다. */
    private void anonymous(ResultActions result) throws Exception {
        var body = result.andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain("academyId", "ownerId", "jobRequestId", "title", "dutyNote",
                "extraNote", "contact", "address", "otherSubjectName", "closesAt", "rowVersion",
                "별빛배움터", "초등 미술 수업", "수채화 실기", id.toString(), academy.toString(), owner.id().toString());
    }

    /** 강사 역할을 쿼리에 넣어도 게스트·원장에게는 시군구 요약만 보인다. */
    @Test
    void summaryForVisitorsAndNonInstructors() throws Exception {
        int number = publish(id);
        var before = events();
        for (String token : new String[]{null, bearer(owner.id()), bearer(member("OPERATOR"))}) {
            var request = get(BOARD + "/" + number + "?role=INSTRUCTOR");
            if (token != null) request.header("Authorization", token);
            anonymous(mvc.perform(request)
                    .andExpect(jsonPath("$.publicNo").value(number))
                    .andExpect(jsonPath("$.districtId").value("4719000000"))
                    .andExpect(jsonPath("$.districtName").value("구미시"))
                    .andExpect(jsonPath("$.subjects[0]").value("ART"))
                    .andExpect(jsonPath("$.workType").value("REGULAR"))
                    .andExpect(jsonPath("$.daysLeft").isNumber())
                    .andExpect(jsonPath("$.payMin").value(22000))
                    .andExpect(jsonPath("$.teaching").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.workRegionId").doesNotHaveJsonPath()));
        }
        anonymous(mvc.perform(get(BOARD + "?districtId=4719000000&subject=ART&size=1"))
                .andExpect(jsonPath("$.items[0].publicNo").value(number))
                .andExpect(jsonPath("$.items[0].teaching").doesNotHaveJsonPath()));
        assertThat(events()).isEqualTo(before);
    }

    /** 앱 Bearer와 웹 쿠키 모두 강사 권한 검사를 통과해야 세부 조건이 보인다. */
    @Test
    void instructorOnlyDetailsOnListAndDetail() throws Exception {
        int number = publish(id);
        UUID teacher = member("INSTRUCTOR");
        var auth = bearer(teacher);
        anonymous(mvc.perform(get(BOARD + "?subject=ART&districtId=4719000000&workRegionId=4719010100"
                        + "&grade=ELEM_LOW&weekday=2&size=1").header("Authorization", auth))
                .andExpect(jsonPath("$.items[0].publicNo").value(number))
                .andExpect(jsonPath("$.items[0].teaching.workRegionId").value("4719010100"))
                .andExpect(jsonPath("$.items[0].teaching.grades").value(hasItem("ELEM_LOW")))
                .andExpect(jsonPath("$.items[0].teaching.slots[0].weekday").value(2))
                .andExpect(jsonPath("$.items[0].teaching.slots[0].startMin").value(900)));
        var access = service.login(address(teacher), PASSWORD, Mode.SESSION).access();
        anonymous(mvc.perform(get(BOARD + "/" + number).cookie(new Cookie("__Host-baton-access", access)))
                .andExpect(jsonPath("$.publicNo").value(number))
                .andExpect(jsonPath("$.teaching.minCareerMonths").value(0))
                .andExpect(jsonPath("$.teaching.locality").isNotEmpty())
                .andExpect(jsonPath("$.teaching.startNegotiable").value(true)));
        mvc.perform(get(BOARD + "?grade=H2").header("Authorization", auth))
                .andExpect(jsonPath("$.items[*].publicNo", not(hasItem(number))));
    }

    /** 비회원이 동·요일로 상세 조건을 추정하거나 타인 공고의 관리 API에 들어갈 수 없다. */
    @Test
    void checksFiltersAndDoesNotExposeOwnerEndpoints() throws Exception {
        int number = publish(id);
        mvc.perform(get(BOARD + "?workRegionId=4719010100")).andExpect(status().isForbidden());
        mvc.perform(get(BOARD + "?weekday=2").header("Authorization", bearer(owner.id())))
                .andExpect(status().isForbidden());
        mvc.perform(get(BOARD + "?grade=ELEM_LOW")).andExpect(status().isForbidden());
        mvc.perform(get(BOARD + "?size=51")).andExpect(status().isBadRequest());
        mvc.perform(get(BOARD + "?subject=UNKNOWN")).andExpect(status().isBadRequest());
        mvc.perform(get(BOARD + "?districtId=4719010100")).andExpect(status().isBadRequest());
        mvc.perform(get(BOARD + "/" + number).header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/job-requests")).andExpect(status().isUnauthorized());
        mvc.perform(post(BOARD)).andExpect(status().isUnauthorized());
    }

    /** 마감 작업 전후나 비공개 여부로 비공개 공고의 존재를 알아내지 못한다. */
    @Test
    void hidesUnpublishedAndPastDeadline() throws Exception {
        int number = jobs.detail(owner, id).publicNo();
        hidden(number);
        openJob();
        hidden(number);
        jobs.change(owner, id, 1, Type.BOARD_ON);
        verification("PENDING");
        mvc.perform(get(BOARD + "/" + number)).andExpect(status().isOk());
        verification("REJECTED");
        hidden(number);
        verification("APPROVED");
        jobs.change(owner, id, 2, Type.PAUSED);
        hidden(number);
        jobs.change(owner, id, 3, Type.RESUMED);
        expire();
        hidden(number);
        mvc.perform(get(BOARD + "/2147483647")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    /** 목록과 상세가 같은 공개 범위를 지켜야 한다. */
    private void hidden(int number) throws Exception {
        mvc.perform(get(BOARD + "/" + number)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get(BOARD)).andExpect(jsonPath("$.items[*].publicNo", not(hasItem(number))));
    }

    /** 공고가 남아 있어도 이용 정지된 원장과 자격을 잃은 학원은 공개하지 않는다. */
    @Test
    void rejectsPostsFromSuspendedAccounts() throws Exception {
        int number = publish(id);
        db.update("update account set status='SUSPENDED' where id=?", owner.id());
        hidden(number);
    }

    /** 공개 번호 순서로 넘기며 앞 페이지의 공개 설정 변경이 다음 공고를 밀어내지 않는다. */
    @Test
    void continuesAfterTheCursorEvenWhenAPostIsHidden() throws Exception {
        int first = publish(id);
        var other = jobs.create(owner, academy, JobFixtures.complete(deadline)).id();
        int second = publish(other);
        mvc.perform(get(BOARD + "?size=1")).andExpect(jsonPath("$.items[0].publicNo").value(second))
                .andExpect(jsonPath("$.nextCursor").value(Integer.toString(second)));
        jobs.change(owner, other, 2, Type.BOARD_OFF);
        mvc.perform(get(BOARD + "?size=1&cursor=" + second))
                .andExpect(jsonPath("$.items[0].publicNo").value(first));
        hidden(second);
        jobs.change(owner, id, 2, Type.CLOSED);
        hidden(first);
    }
}
