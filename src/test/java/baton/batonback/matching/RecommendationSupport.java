package baton.batonback.matching;

import baton.batonback.shared.ErrorCode;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.json.JsonMapper;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.academy.application.command.AcademyService;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.instructor.application.command.ProfileService;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.Preferences;
import baton.batonback.instructor.domain.SubjectGrade;
import baton.batonback.instructor.domain.WeeklySlot;
import baton.batonback.job.JobFixtures;
import baton.batonback.job.application.command.JobService;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.matching.application.query.CandidateSelection;
import baton.batonback.platform.CurrentUser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** 운영 DB와 분리한 테스트에서 호출 순서를 직접 제어한다. */
@TestPropertySource(properties = {"baton.matching.enabled=false", "baton.job.auto-pause.enabled=false"})
abstract class RecommendationSupport extends AuthenticatedApiSupport {

    @Autowired protected JsonMapper codec;
    @Autowired protected CandidateSelection selection;
    @Autowired protected ProfileService profiles;
    @Autowired protected JobService jobs;
    @Autowired protected AcademyService academies;
    @Autowired protected TransactionTemplate tx;
    protected CurrentUser owner;
    protected UUID academy;
    protected UUID job;
    protected UUID teacher;
    protected final List<UUID> teachers = new ArrayList<>();

    /** 게시판에 비공개인 공고와 조건이 맞는 강사를 각각 하나 만든다. */
    @BeforeEach
    void prepare() {
        owner = new CurrentUser(member("OWNER"), "OWNER");
        academy = academies.create(owner, new AcademyDetails(null, "은하미술학원", "4719010100",
                null, "054-111-2222", null, null, null)).id();
        db.update("update academy set verification_status='APPROVED' where id=?", academy);
        job = open();
        teacher = searching(29000L);
    }

    /** 다음 테스트의 후보 묶음에 이전 강사와 공고가 섞이지 않도록 한다. */
    @AfterEach
    void deactivate() {
        for (UUID id : teachers) {
            db.update("update instructor_profile set search_status='PAUSED' where account_id=?", id);
        }
        db.update("update job_request set status='PAUSED' where academy_id=?", academy);
    }

    /** 사흘 뒤 마감하는 공고를 실제 서비스로 모집 시작한다. */
    protected UUID open() {
        var id = jobs.create(owner, academy, JobFixtures.complete(Instant.now().plusSeconds(3 * 86400))).id();
        jobs.change(owner, id, 0, JobEvent.Type.OPENED);
        return id;
    }

    /** 공고에 맞는 초등 미술 수업을 지원하는 프로필이다. */
    protected Preferences conditions(long hourly) {
        return new Preferences(12, "LONG", null, true, null, List.of("REGULAR"),
                hourly, null, null, List.of("NONE"), null, Map.of("teaching", "REQUIRED",
                "region", "REQUIRED", "schedule", "REQUIRED", "pay", "NEGOTIABLE", "duties", "REQUIRED"),
                List.of(new SubjectGrade("ART", "ELEM_LOW"), new SubjectGrade("ART", "ELEM_HIGH")),
                List.of("4719000000"), List.of(new WeeklySlot(2, 840, 1080)));
    }

    /** 구직 시작 경로와 추천 가능 여부의 입력값을 일치시킨다. */
    protected UUID searching(long hourly) {
        var user = new CurrentUser(member("INSTRUCTOR"), "INSTRUCTOR");
        teachers.add(user.id());
        var current = profiles.save(user, 0, null, conditions(hourly), "비공개 소개", null);
        profiles.search(user, current.conditionVersion(), current.updatedAt(), InstructorProfile.Status.SEARCHING);
        return user.id();
    }

    /** 구직자 본인으로 서비스에 요청한다. */
    protected CurrentUser instructor() {
        return new CurrentUser(teacher, "INSTRUCTOR");
    }

    /** 두 요청이 서로 다른 트랜잭션을 열도록 시작점만 동기화한다. */
    protected List<Boolean> race(Runnable first, Runnable second) throws Exception {
        return race(first, second, baton.batonback.shared.CommonErrorCode.STATE_CONFLICT);
    }

    /** 인증 수단 삭제 등 두 번째 요청이 받을 수 있는 결과를 해당 시나리오에서만 지정한다. */
    protected List<Boolean> race(Runnable first, Runnable second, ErrorCode... expected) throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = pool.submit(() -> runAtGate(gate, first, expected));
            var right = pool.submit(() -> runAtGate(gate, second, expected));
            return List.of(left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS));
        }
    }

    /** 먼저 처리된 요청으로 인해 명시한 오류만 예상한 실패로 인정한다. */
    private boolean runAtGate(CyclicBarrier gate, Runnable action, ErrorCode[] expected) throws Exception {
        gate.await(5, TimeUnit.SECONDS);
        try {
            action.run();
            return true;
        } catch (baton.batonback.shared.BusinessException conflict) {
            assertThat(conflict.errorCode()).isIn(List.of(expected));
            return false;
        }
    }

    /** 실제 공고의 마감과 버전은 유지하며 지정한 조건만 교체한다. */
    protected JobDetails edited(String original, String replacement) {
        var details = jobs.detail(owner, job).details();
        var text = codec.writeValueAsString(details);
        assertThat(text).contains(original);
        return codec.readValue(text.replace(original, replacement), JobDetails.class);
    }
}
