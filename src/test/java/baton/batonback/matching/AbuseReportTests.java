package baton.batonback.matching;

import baton.batonback.safety.application.command.AccountBlocks;
import baton.batonback.safety.application.command.ReportIntake;
import baton.batonback.safety.domain.AbuseReport.Category;
import baton.batonback.safety.domain.AbuseReport.Submission;
import baton.batonback.safety.domain.AbuseReport.Type;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 추천 회차를 사용해 접수 사본, 권한과 요청 중복을 확인한다. */
class AbuseReportTests extends DisclosureSupport {

    @Autowired private ReportIntake intake;
    @Autowired private AccountBlocks blocks;

    /** 정식 인증 필터를 거쳐 신고한다. */
    private ResultActions submit(UUID member, String body) throws Exception {
        return mvc.perform(post("/api/v1/reports").header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 이번 추천 회차의 원장 공고를 신고한다. */
    private Submission request() {
        var round = db.queryForObject("select id from match_round where case_id=?", UUID.class, id);
        return new Submission(UUID.randomUUID(), id, round, Category.JOB_CONTENT, Type.FALSE_JOB, "급여 조건 확인 요청");
    }

    /** 사용자 요청만 만들고 익명 사본이나 상대 회원 번호는 보내지 않는다. */
    private String body(Submission s) {
        return """
                {"requestId":"%s","caseId":"%s","roundId":"%s","category":"%s","reportType":"%s","reason":"%s"}
                """.formatted(s.requestId(), s.caseId(), s.roundId(), s.category(), s.type(), s.reason()).strip();
    }

    /** 접수 당시의 공개 조건만 남기며 동의한 연락처도 신고 증거에는 넣지 않는다. */
    @Test
    void snapshotsOnlyAnonymousFields() throws Exception {
        agreed();
        int notices = count("select count(*) from notification where case_id=?");
        var request = request();
        var result = submit(teacher, body(request)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(result).size()).isOne();
        assertThat(json.readTree(result).get("reportNo").asString()).matches("RPT-[0-9]{4}-[0-9]{4,}");
        assertThat(count("select count(*) from notification where case_id=?")).isEqualTo(notices);
        assertThat(active()).isEqualTo(2);
        assertThat(count("select count(*) from abuse_report where target_case_id=? and target_job_id is not null")).isOne();
        var snapshot = snapshot();
        assertThat(snapshot).contains("jobVersion", "instructorVersion", "ART", "payMin", "minimumPay",
                request.roundId().toString()).doesNotContain(owner.id().toString(), teacher.toString(), job.toString(),
                NAME, PHONE, VENUE, ADDRESS, "비공개 소개", "은하미술", "Intent");
        blocks.block(owner, id);
        db.update("update job_request set pay_min=1 where id=?", job);
        assertThat(snapshot()).isEqualTo(snapshot);
        assertThat(db.queryForObject("select count(*) from account_sanction where account_id=?", Integer.class,
                owner.id())).isZero();
    }

    /** DB가 저장한 JSON을 현재 조건과 무관하게 확인한다. */
    private String snapshot() {
        return db.queryForObject("select reported_snapshot::text from abuse_report where target_case_id=?", String.class, id);
    }

    /** 당사자라 해도 다른 공고의 추천 회차, 상대 계정이나 사본을 지정할 수 없다. */
    @Test
    void rejectsSpoofedInput() throws Exception {
        var input = request();
        var original = body(input);
        var another = match(open());
        var wrong = db.queryForObject("select id from match_round where case_id=?", UUID.class, another);
        submit(member("INSTRUCTOR"), original).andExpect(status().isNotFound());
        submit(teacher, original.replace(input.roundId().toString(), wrong.toString())).andExpect(status().isNotFound());
        submit(owner.id(), original).andExpect(status().isBadRequest());
        submit(teacher, original.replace("FALSE_JOB", "UNKNOWN")).andExpect(status().isBadRequest());
        submit(teacher, original.replace("}", ",\"reportedSnapshot\":{}}")).andExpect(status().isBadRequest());
        submit(teacher, original.replace("}", ",\"targetAccountId\":\"" + teacher + "\"}"))
                .andExpect(status().isBadRequest());
        assertThat(count("select count(*) from abuse_report where target_case_id=?")).isZero();
    }

    /** 원장은 매칭한 강사 프로필에 대해 신고할 수 있고 동일 키로는 내용을 변경할 수 없다. */
    @Test
    void profileReport() throws Exception {
        var original = body(request()).replace("JOB_CONTENT", "PROFILE_CONTENT").replace("FALSE_JOB", "FALSE_PROFILE");
        submit(owner.id(), original).andExpect(status().isOk());
        submit(owner.id(), original.replace("FALSE_PROFILE", "OTHER")).andExpect(status().isConflict());
        assertThat(db.queryForObject("select target_account_id from abuse_report where target_case_id=?",
                UUID.class, id)).isEqualTo(teacher);
    }

    /** 다른 요청은 별도 번호, 동시에 재시도한 요청은 기존 번호를 받는다. */
    @Test
    void serializesNumbersAndRetries() throws Exception {
        var same = request();
        race(() -> intake.submit(instructor(), same), () -> intake.submit(instructor(), same));
        assertThat(count("select count(*) from abuse_report where target_case_id=?")).isOne();
        race(() -> intake.submit(instructor(), request()), () -> intake.submit(instructor(), request()));
        assertThat(count("select count(distinct report_no) from abuse_report where target_case_id=?")).isEqualTo(3);
    }
}
