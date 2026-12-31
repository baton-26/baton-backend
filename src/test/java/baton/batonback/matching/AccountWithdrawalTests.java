package baton.batonback.matching;

import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.account.api.AccountMeasures;
import baton.batonback.account.application.command.AccountWithdrawal;
import baton.batonback.account.application.command.EmailSignUpCommand;
import baton.batonback.account.application.command.EmailSignUpService;
import baton.batonback.account.application.command.LoginService.Grant;
import baton.batonback.account.application.command.PasswordResetService;
import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.application.port.LoginStore;
import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.account.domain.account.SocialIdentity;
import baton.batonback.account.domain.terms.TermsSelection;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.domain.Review;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 회원 탈퇴 시 인증, 모집, 면접, 이력과 별도 저장소의 정리 시점을 확인한다. */
@TestPropertySource(properties = "baton.signup.enabled=true")
class AccountWithdrawalTests extends SanctionSupport {

    private static final String PATH = "/api/v1/accounts/me/withdraw";
    private static final String BODY = "{\"password\":\"" + PASSWORD + "\",\"confirmed\":true}";
    @Autowired private AccountWithdrawal withdrawal;
    @Autowired private EmailSignUpService signUps;
    @Autowired private PasswordResetService passwords;
    @Autowired private HiringDecisions finalDecisions;
    @Autowired private AccountMeasures measures;
    @Autowired private AccessTokens tokens;
    @Autowired private PrivateInformation privateInfo;
    @MockitoSpyBean private LoginStore logins;

    /** 기기별로 독립된 접근 토큰과 재발급 토큰을 발급한다. */
    private Grant device(CurrentUser user) {
        return service.login(address(user.id()), PASSWORD, Mode.APP);
    }

    /** 본인 인증을 거친 앱의 요청이다. */
    private ResultActions leave(Grant grant, String body) throws Exception {
        return mvc.perform(post(PATH).header("Authorization", "Bearer " + grant.access())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** DB에서 탈퇴 상태가 확정된 뒤에는 Redis의 기기 기록 유무와 관계없이 접근과 갱신을 거부한다. */
    private void denied(Grant grant) {
        assertThatThrownBy(() -> service.verify(grant.access(), true)).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.errorCode()).isEqualTo(CommonErrorCode.AUTH_LOGIN_REQUIRED));
        assertThatThrownBy(() -> service.refresh(grant.refresh(), true)).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.errorCode()).isEqualTo(CommonErrorCode.AUTH_LOGIN_REQUIRED));
    }

    /** 탈퇴 대상은 본인으로 고정하고 현재 비밀번호와 확인 의사를 모두 검사한다. */
    @Test
    void requiresAccountHolderAndFreshPassword() throws Exception {
        var grant = device(instructor());
        leave(grant, BODY.replace("true", "false")).andExpect(status().isBadRequest());
        leave(grant, BODY.replace(PASSWORD, "wrong")).andExpect(status().isUnauthorized());
        leave(grant, BODY.replace("}", ",\"accountId\":\"" + owner.id() + "\"}")).andExpect(status().isBadRequest());
        leave(device(operator), BODY).andExpect(status().isForbidden());
        assertThatThrownBy(() -> withdrawal.withdraw(owner, grant.access(), true, PASSWORD))
                .isInstanceOf(BusinessException.class);
        db.update("update auth_identity set credential_version=credential_version+1 where account_id=?", teacher);
        assertThatThrownBy(() -> withdrawal.withdraw(instructor(), grant.access(), true, PASSWORD))
                .isInstanceOf(BusinessException.class);
        assertThat(state(teacher)).isEqualTo("ACTIVE");
        assertThat(state(owner.id())).isEqualTo("ACTIVE");
    }

    /** 웹은 CSRF를 검사하고 탈퇴 성공 응답에만 두 쿠키의 즉시 만료를 전달한다. */
    @Test
    void clearsWebCookiesAfterCommit() throws Exception {
        var grant = service.login(address(teacher), PASSWORD, Mode.SESSION);
        var access = new Cookie("__Host-baton-access", grant.access());
        mvc.perform(post(PATH).cookie(access).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        var csrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn().getResponse();
        var token = json.readTree(csrf.getContentAsString());
        var response = mvc.perform(post(PATH).cookie(access, csrf.getCookie("__Host-baton-csrf"))
                .header(token.get("header").asString(), token.get("token").asString())
                .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isNoContent()).andReturn().getResponse();
        // 보안 필터가 CSRF 쿠키도 지울 수 있으므로 인증 쿠키 두 개의 이름과 만료를 검사한다.
        for (var name : java.util.List.of("__Host-baton-access", "__Host-baton-refresh")) {
            assertThat(response.getHeaders("Set-Cookie")).anySatisfy(cookie ->
                    assertThat(cookie).startsWith(name + "=").contains("Max-Age=0", "HttpOnly", "Secure"));
        }
        assertThat(state(teacher)).isEqualTo("WITHDRAWN");
    }

    /** 탈퇴자와 미가입자에게 같은 오류를 주고 같은 주소로 새 회원을 만들 수 있다. */
    @Test
    void forgetsCredentialsAndAllowsFreshSignUp() throws Exception {
        agreed();
        var email = address(teacher);
        passwords.request(email);
        assertThat(db.queryForObject("select count(*) from auth_challenge where account_id=?", Integer.class, teacher))
                .isPositive();
        leave(device(instructor()), BODY).andExpect(status().isNoContent());
        for (var candidate : List.of(email, address(UUID.randomUUID()))) {
            assertThatThrownBy(() -> service.login(candidate, PASSWORD, Mode.APP))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(AccountErrorCode.AUTH_INVALID_CREDENTIALS));
        }
        assertThat(db.queryForObject("""
                select email is null and phone is null and name is null and email_verified_at is null
                    and not notify_email and erased_at is not null from account where id=?
                """, Boolean.class, teacher)).isTrue();
        for (var table : List.of("auth_challenge", "auth_identity", "terms_acceptance")) {
            assertThat(db.queryForObject("select count(*) from " + table + " where account_id=?", Integer.class, teacher))
                    .isZero();
        }
        assertThat(count("select count(*) from match_round where case_id=? and snapshot='{\"erased\":true}'")).isOne();
        assertThat(db.queryForObject("select count(*) from instructor_region where instructor_id=?", Integer.class, teacher))
                .isZero();
        assertThat(db.queryForObject("select count(*) from notification where recipient_id=?", Integer.class, teacher))
                .isZero();
        var terms = List.of(new TermsSelection("SERVICE_TERMS", "0.1"), new TermsSelection("PRIVACY_POLICY", "0.1"));
        var fresh = signUps.signUp(new EmailSignUpCommand(email, PASSWORD, "INSTRUCTOR", terms)).accountId();
        assertThat(fresh).isNotEqualTo(teacher);
        assertThat(db.queryForObject("select count(*) from match_case where instructor_id=?", Integer.class, fresh))
                .isZero();
        assertThat(state(teacher)).isEqualTo("WITHDRAWN");
    }

    /** 구버전 탈퇴자도 동일하게 파기하고 두 번째 실행에는 이벤트와 버전을 중복 기록하지 않는다. */
    @Test
    void backfillsOnlyWithdrawnAccounts() {
        UUID legacy = member("INSTRUCTOR");
        db.update("update account set status='WITHDRAWN', withdrawn_at=now() where id=?", legacy);
        assertThatThrownBy(() -> service.login(address(legacy), PASSWORD, Mode.APP))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccountErrorCode.AUTH_INVALID_CREDENTIALS));
        withdrawal.erasePending();
        withdrawal.erasePending();
        assertThat(db.queryForObject("""
                select erased_at is not null and email is null and info_version=2 from account where id=?
                """, Boolean.class, legacy)).isTrue();
        assertThat(device(instructor()).user().id()).isEqualTo(teacher);
    }

    /** 최초 탈퇴만 저장되며 이미 발급된 다른 기기의 로그인도 사용할 수 없다. */
    @Test
    void withdrawsOnceAcrossDevices() throws Exception {
        agreed();
        var first = device(instructor());
        var second = device(instructor());
        leave(first, BODY).andExpect(status().isNoContent());
        leave(first, BODY).andExpect(status().isUnauthorized());
        assertThat(logins.find(tokens.parse(first.access()).sid())).isNull();
        assertThat(logins.find(tokens.parse(second.access()).sid())).isNull();
        denied(first);
        denied(second);
        assertThatThrownBy(() -> device(instructor())).isInstanceOf(BusinessException.class);
        assertThat(db.queryForObject("""
                select withdrawn_at is not null and erased_at is not null and status='WITHDRAWN' from account where id=?
                """, Boolean.class, teacher)).isTrue();
        assertThat(searchStatus()).isEqualTo("PAUSED");
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='ACCOUNT_WITHDRAWN'"))
                .isEqualTo(2);
        assertThat(notices("INTERVIEW_CANCELLED")).isOne();
        assertThat(db.queryForObject("select count(*) from audit_event where actor_id=? and action='WITHDRAW'",
                Integer.class, teacher)).isOne();
        var newlyOpened = open();
        assertThat(batch.fill(newlyOpened)).isZero();
        tx.executeWithoutResult(status -> measures.resumeIfEligible(teacher));
        assertThat(state(teacher)).isEqualTo("WITHDRAWN");
    }

    /** 소셜 재인증도 동일한 탈퇴 트랜잭션으로 구직, 면접, 정보 공개와 다른 기기 접근을 정리한다. */
    @Test
    void socialWithdrawalEndsMatchingOnlyForSameProviderAndMember() {
        agreed();
        var current = device(instructor());
        var other = device(instructor());
        var claims = tokens.parse(current.access());
        db.update("update auth_identity set provider='NAVER',provider_subject=?,password_hash=null where account_id=?",
                teacher.toString(), teacher);
        var wrong = new SocialIdentity(AuthProvider.GOOGLE, teacher.toString(), null, false);
        assertThatThrownBy(() -> withdrawal.withdrawSocial(instructor(), claims, wrong))
                .isInstanceOf(BusinessException.class);
        assertThat(active()).isEqualTo(2);
        var verified = new SocialIdentity(AuthProvider.NAVER, teacher.toString(), null, false);
        withdrawal.withdrawSocial(instructor(), claims, verified);
        assertThat(state(teacher)).isEqualTo("WITHDRAWN");
        assertThat(searchStatus()).isEqualTo("PAUSED");
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='ACCOUNT_WITHDRAWN'"))
                .isEqualTo(2);
        assertThat(notices("INTERVIEW_CANCELLED")).isOne();
        denied(current);
        denied(other);
    }

    /** 원장의 모집 중·중지 공고를 닫고 기존 추천을 정리하되 과거 경고와 신고는 지우지 않는다. */
    @Test
    void closesJobsAndKeepsReports() throws Exception {
        var warning = resolve(instructor(), Review.Action.WARNING);
        var verification = UUID.randomUUID();
        db.update("""
                insert into verification_case(id,academy_id,kind,root_case_id,round_no,subject_version,
                    submitted_snapshot,status,submitted_at,verification_type,internal_note)
                values (?,?,'ACADEMY',?,1,1,'{"contact":"삭제 대상"}','PENDING',now(),'INITIAL','검수 메모')
                """, verification, academy, verification);
        var paused = open();
        jobs.change(owner, paused, jobs.detail(owner, paused).rowVersion(), JobEvent.Type.PAUSED);
        var current = open();
        assertThat(batch.fill(current)).isOne();
        leave(device(owner), BODY).andExpect(status().isNoContent());
        assertThat(db.queryForObject("""
                select name is null and name_key is null and contact is null and contact_key is null and address is null
                from academy where id=?
                """, Boolean.class, academy)).isTrue();
        assertThat(db.queryForObject("""
                select submitted_snapshot='{}' and internal_note is null and erased_at is not null
                from verification_case where id=?
                """, Boolean.class, verification)).isTrue();
        assertThat(db.queryForObject("select count(*) from job_subject where job_request_id=?", Integer.class, job))
                .isZero();
        for (var key : List.of(job, current, paused)) {
            assertThat(jobs.detail(owner, key).status()).isEqualTo(JobStatus.CLOSED);
            assertThat(db.queryForObject("select count(*) from job_event where job_request_id=? and event_type='CLOSED'",
                    Integer.class, key)).isOne();
        }
        assertThat(db.queryForObject("select count(*) from match_case where owner_id=? and state<>'CLOSED'",
                Integer.class, owner.id())).isZero();
        assertThat(db.queryForObject("""
                select count(*) from account_sanction s join abuse_report r on r.id=s.report_id
                where s.report_id=? and r.status='RESOLVED'
                """, Integer.class, warning)).isOne();
    }

    /** DB 실패 시 동의와 구직, 현재 기기 로그인 기록까지 그대로 유지한다. */
    @Test
    void failureBeforeCommitDoesNotLogOut() {
        agreed();
        var grant = device(instructor());
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            withdrawal.withdraw(instructor(), grant.access(), true, PASSWORD);
            assertThat(state(teacher)).isEqualTo("WITHDRAWN");
            // 같은 트랜잭션의 마지막 쓰기를 PostgreSQL 제약 위반으로 실패시킨다.
            db.update("insert into audit_event(id) values (?)", UUID.randomUUID());
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(state(teacher)).isEqualTo("ACTIVE");
        assertThat(searchStatus()).isEqualTo("SEARCHING");
        assertThat(active()).isEqualTo(2);
        assertThat(notices("INTERVIEW_CANCELLED")).isZero();
        assertThat(service.verify(grant.access(), true).id()).isEqualTo(teacher);
    }

    /** 인증을 통과한 뒤 탈퇴가 먼저 확정된 요청이 주소나 타 학원의 연락처를 다시 저장하지 못한다. */
    @Test
    void staleRequestsCannotReintroducePrivateData() throws Exception {
        leave(device(owner), BODY).andExpect(status().isNoContent());
        var details = new AcademyDetails(null, "은하미술학원", "4719010100",
                null, "054-111-2222", null, null, null);
        assertThatThrownBy(() -> academies.create(owner, details)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.AUTH_FORBIDDEN));
        leave(device(instructor()), BODY).andExpect(status().isNoContent());
        assertThatThrownBy(() -> profiles.exclude(instructor(), "은하미술", "4719000000", null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.AUTH_FORBIDDEN));
    }

    /** 트랜잭션 종료 후 Redis 삭제만 실패하면 잔여 기록으로 재발급할 수 없어야 한다. */
    @Test
    void redisCleanupFailureDoesNotRestoreAccess() throws Exception {
        var grant = device(instructor());
        var sid = tokens.parse(grant.access()).sid();
        doThrow(new RedisConnectionFailureException("기기 정리 실패")).when(logins).end(sid);
        leave(grant, BODY).andExpect(status().isNoContent());
        assertThat(logins.find(sid)).isNotNull();
        assertThat(state(teacher)).isEqualTo("WITHDRAWN");
        denied(grant);
    }

    /** 한 번 확정된 채용은 탈퇴 이후에도 남고 채용 후 유효하던 양측 동의만 종료한다. */
    @Test
    void retainsConfirmedHiring() throws Exception {
        held();
        reports.report(owner, id, hire(false));
        finalDecisions.respond(instructor(), id, Hiring.Answer.CONFIRM);
        assertThat(active()).isEqualTo(2);
        leave(device(instructor()), BODY).andExpect(status().isNoContent());
        assertThat(count("""
                select count(*) from match_case where id=? and close_reason='HIRED' and hiring_confirmed_at is not null
                """)).isOne();
        assertThat(active()).isZero();
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
    }

    /** 동시에 들어온 탈퇴는 하나만 확정되며 추후의 신고 결정으로 회원이 정지 상태로 돌아가지 않는다. */
    @Test
    void concurrentRequestsAndLaterDecision() throws Exception {
        var report = submit(owner);
        review.start(operator, report, 0);
        var grant = device(instructor());
        Runnable request = () -> withdrawal.withdraw(instructor(), grant.access(), true, PASSWORD);
        assertThat(race(request, request, CommonErrorCode.AUTH_LOGIN_REQUIRED))
                .containsExactlyInAnyOrder(true, false);
        review.resolve(operator, report, 1, decision(Review.Action.SUSPEND_30));
        assertThat(state(teacher)).isEqualTo("WITHDRAWN");
        assertThat(db.queryForObject("select count(*) from account_sanction where report_id=?", Integer.class, report))
                .isZero();
        assertThat(db.queryForObject("select status from abuse_report where id=?", String.class, report))
                .isEqualTo("RESOLVED");
    }

    /** 탈퇴와 채용 보고 순서가 달라도 강사가 답하지 못하면 운영자의 판단을 기다린다. */
    @Test
    void keepsHeldInterviewForOperator() throws Exception {
        held();
        var grant = device(instructor());
        race(() -> withdrawal.withdraw(instructor(), grant.access(), true, PASSWORD),
                () -> reports.report(owner, id, hire(false)));
        deadlines.check(id);
        assertThat(count("select count(*) from interview where case_id=? and held_status='HELD'")).isOne();
        assertThat(count("select count(*) from match_case where id=? and hiring_outcome='UNDER_REVIEW'")).isOne();
        assertThat(active()).isZero();
        assertThat(notices("HIRING_CONFIRMED")).isZero();
    }

    /** 새로 발급받은 기기나 재발급에 성공한 토큰도 탈퇴 커밋을 넘어 사용할 수 없다. */
    @Test
    void racesLoginAndRefresh() throws Exception {
        var grant = device(instructor());
        var other = device(instructor());
        var updated = new AtomicReference<>(other);
        race(() -> withdrawal.withdraw(instructor(), grant.access(), true, PASSWORD), () ->
                beforeWithdrawal(() -> updated.set(service.refresh(other.refresh(), true))));
        denied(updated.get());
        var ownerGrant = device(owner);
        var login = new AtomicReference<>(ownerGrant);
        race(() -> withdrawal.withdraw(owner, ownerGrant.access(), true, PASSWORD),
                () -> beforeWithdrawal(() -> login.set(device(owner))));
        denied(login.get());
    }

    /** 탈퇴 전 대기하던 공고 재개와 추천이 탈퇴 후 모집을 열지 않는다. */
    @Test
    void concurrentRecruitmentAndRecommendations() throws Exception {
        var paused = open();
        jobs.change(owner, paused, jobs.detail(owner, paused).rowVersion(), JobEvent.Type.PAUSED);
        var version = jobs.detail(owner, paused).rowVersion();
        var grant = device(owner);
        race(() -> withdrawal.withdraw(owner, grant.access(), true, PASSWORD), () ->
                beforeWithdrawal(() -> jobs.change(owner, paused, version, JobEvent.Type.RESUMED)));
        assertThat(jobs.detail(owner, paused).status()).isEqualTo(JobStatus.CLOSED);
        assertThat(batch.fill(paused)).isZero();
    }

    /** 다른 공고의 추천과 면접 확정을 각각 탈퇴와 겹치게 한다. */
    @Test
    void noNewRecommendationOrConfirmation() throws Exception {
        var another = open();
        var slot = proposals.propose(owner, id, 1, times, VENUE).slotIds().getFirst();
        decisions.select(instructor(), id, 1, slot);
        var grant = device(instructor());
        race(() -> withdrawal.withdraw(instructor(), grant.access(), true, PASSWORD), () -> {
            batch.fill(another);
            beforeWithdrawal(() -> decisions.confirm(owner, id, 1, slot));
        });
        assertThat(count("select count(*) from interview where case_id=? and state='CANCELLED'")).isOne();
        assertThat(db.queryForObject("select count(*) from match_case where instructor_id=? and state<>'CLOSED'",
                Integer.class, teacher)).isZero();
    }

    /** 동시에 요청한 열람의 순서와 관계없이 커밋 이후의 추가 열람은 거절된다. */
    @Test
    void noReadAfterLeaving() throws Exception {
        agreed();
        var grant = device(instructor());
        race(() -> withdrawal.withdraw(instructor(), grant.access(), true, PASSWORD),
                () -> beforeWithdrawal(() -> privateInfo.read(owner, id)));
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        assertThat(active()).isZero();
    }

    /** 위 경합에서 탈퇴가 먼저 끝났다면 인증 또는 권한 상실과 버전 충돌만 허용한다. */
    private void beforeWithdrawal(Runnable request) {
        try {
            request.run();
        } catch (BusinessException ex) {
            assertThat(ex.errorCode()).isIn(CommonErrorCode.AUTH_LOGIN_REQUIRED, CommonErrorCode.AUTH_FORBIDDEN,
                    CommonErrorCode.RESOURCE_NOT_FOUND, CommonErrorCode.STATE_CONFLICT, AccountErrorCode.AUTH_INVALID_CREDENTIALS);
        }
    }
}
