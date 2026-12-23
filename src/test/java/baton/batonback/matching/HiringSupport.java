package baton.batonback.matching;

import baton.batonback.matching.application.command.HiringDeadlines;
import baton.batonback.matching.application.command.HiringReports;
import baton.batonback.matching.application.command.InterviewAttendance;
import baton.batonback.matching.application.command.InterviewDeadlineSweep;
import baton.batonback.matching.application.query.HiringQuery;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.matching.domain.matchcase.Hiring.Outcome;
import baton.batonback.matching.domain.matchcase.Hiring.Report;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 채용 보고와 확인 테스트가 동일한 실제 면접 완료 경로를 사용한다. */
abstract class HiringSupport extends DisclosureSupport {

    @Autowired protected InterviewAttendance attendance;
    @Autowired protected HiringReports reports;
    @Autowired protected HiringQuery hiring;
    @Autowired protected HiringDeadlines deadlines;
    @Autowired protected InterviewDeadlineSweep sweep;

    /** 유효한 동의를 유지한 채 실제 진행 여부까지 기록한다. */
    protected void held() {
        var slot = agreed().selectedSlotId();
        expireAll();
        attendance.record(owner, id, new Attendance(1, slot, Attendance.Status.HELD, null, null));
    }

    /** 현재 공고의 버전을 읽고 필요할 때만 모집 종료를 요청한다. */
    protected Report hire(boolean close) {
        return new Report(Outcome.HIRED, close, close ? jobs.detail(owner, job).rowVersion() : null, null);
    }

    /** 해당 매칭의 서비스 알림만 센다. */
    protected int notices(String kind) {
        return db.queryForObject("select count(*) from notification where case_id=? and kind=?", Integer.class, id, kind);
    }

    /** 강사와 원장이 알림에서 들어오는 결과 상세 API다. */
    protected ResultActions result(UUID member) throws Exception {
        return mvc.perform(get("/api/v1/interviews/" + id + "/hiring-result").header("Authorization", bearer(member)));
    }

    /** 실제 운영자 인증 필터와 업무 서비스에서 접근 권한을 확인한다. */
    protected ResultActions admin(UUID actor, String action, String body) throws Exception {
        return mvc.perform(post("/api/v1/admin/interviews/" + id + "/" + action)
                .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
