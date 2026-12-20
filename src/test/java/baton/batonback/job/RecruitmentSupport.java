package baton.batonback.job;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.academy.application.command.AcademyService;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.job.application.command.JobService;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.platform.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** 모집과 마감 통합 테스트별로 본인 계정, 학원, 모집 가능한 초안을 따로 준비한다. */
abstract class RecruitmentSupport extends AuthenticatedApiSupport {

    @Autowired protected JobService jobs;
    @Autowired private AcademyService academies;
    protected CurrentUser owner;
    protected UUID academy;
    protected UUID id;
    protected String path;
    protected Instant deadline;

    /** 매 테스트마다 새 공고를 사용하고 실행일에 관계없이 마감 전 상태로 시작한다. */
    @BeforeEach
    void prepareRecruitment() {
        owner = new CurrentUser(member("OWNER"), "OWNER");
        academy = academies.create(owner, new AcademyDetails(null, "별빛배움터",
                null, null, null, null, null, null)).id();
        verification("APPROVED");
        deadline = Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        id = jobs.create(owner, academy, JobFixtures.complete(deadline)).id();
        path = "/api/v1/job-requests/" + id;
    }

    /** 학원 모듈의 검수 결과별로 구인 모듈이 받은 승인 여부를 확인할 수 있게 한다. */
    protected void verification(String status) {
        db.update("update academy set verification_status=? where id=?", status, academy);
    }

    /** 정상적인 모집 시작과 첫 이력을 만든다. */
    protected void openJob() {
        jobs.change(owner, id, 0, JobEvent.Type.OPENED);
    }

    /** 실제 시간을 기다리지 않고 방금 마감된 공고를 재현한다. */
    protected void expire() {
        db.update("update job_request set closes_at=now() - interval '1 minute' where id=?", id);
    }

    /** 해당 공고에 실제로 커밋한 사건 종류를 확인한다. */
    protected List<String> events() {
        return db.queryForList("select event_type from job_event where job_request_id=?", String.class, id);
    }
}
