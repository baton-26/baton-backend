package baton.batonback.matching;

import baton.batonback.matching.application.command.HiringDecisions;
import baton.batonback.matching.application.command.MatchRetention;
import baton.batonback.matching.application.command.PrivateInformation;
import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.matching.application.query.OperatorHistory;
import baton.batonback.matching.application.query.OperatorNoticeViews;
import baton.batonback.matching.application.schedule.PrivacyScheduler;
import baton.batonback.matching.domain.matchcase.Hiring;
import baton.batonback.matching.domain.matchcase.ReportError;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.ReportRetention;
import baton.batonback.safety.application.query.ReviewQuery;
import baton.batonback.safety.domain.Review;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;

/** 실제 PostgreSQL의 확정·종결 시각을 기준으로 경계 전후의 접근 권한과 물리 파기를 검증한다. */
class PrivacyRetentionTests extends SanctionSupport {

    @MockitoSpyBean private Clock clock;
    @Autowired private HiringDecisions decisions;
    @Autowired private MatchRetention retention;
    @Autowired private ReportRetention reportRetention;
    @Autowired private InterviewQuery interviews;
    @Autowired private PrivateInformation information;
    @Autowired private PrivacyScheduler scheduler;
    @Autowired private ReviewQuery reviewQuery;
    @Autowired private OperatorNoticeViews notices;
    @Autowired private OperatorHistory history;

    /** 다음 새벽까지 DB에 신고 원문이 남아 있어도 30일 정각부터 신고자와 운영자 모두 볼 수 없다. */
    @Test
    void masksResolvedReportBeforeDailyRun() {
        var report = resolve(owner, Review.Action.SUSPEND_INDEFINITE);
        var detail = reviewQuery.detail(operator, report);
        var end = detail.resolvedAt().plus(Duration.ofDays(30));
        at(end.minusSeconds(1));
        review.revoke(operator, report, "정지 해제 사유");
        assertThat(reviewQuery.reply(owner, detail.reportNo()).reporterReply()).isEqualTo("검토를 완료했습니다.");
        assertThat(reviewQuery.detail(operator, report).decision().internalNote()).isEqualTo("내부 메모");
        at(end);
        assertThat(reviewQuery.reply(owner, detail.reportNo()).reporterReply()).isEqualTo("파기됨");
        var hidden = reviewQuery.detail(operator, report);
        assertThat(hidden.reason()).isEqualTo("파기됨");
        assertThat(hidden.reportedSnapshot().path("erased").asBoolean()).isTrue();
        assertThat(hidden.decision().internalNote()).isNull();
        assertThat(hidden.decision().resolution()).isEqualTo("파기됨");
        assertThat(hidden.measure().revokeReason()).isEqualTo("정지 해제 사유");
        at(hidden.measure().revokedAt().plus(Duration.ofDays(30)));
        assertThat(reviewQuery.detail(operator, report).measure().revokeReason()).isEqualTo("파기됨");
        assertThat(db.queryForObject("select internal_note from abuse_report where id=?", String.class, report))
                .isEqualTo("내부 메모");
    }

    /** 공개 안내 본문과 운영자 이력은 정리 지연 시에도 동일한 시점에 만료된다. */
    @Test
    void hidesExpiredMessagesBeforeDailyRun() {
        var end = hired(false).plus(Duration.ofDays(30));
        var target = new Target(null, id);
        db.update("""
                insert into progress_event(id, case_id, event_type, visibility, occurred_at, details)
                values (gen_random_uuid(), ?, 'OPERATOR_NOTICE', 'PARTIES', now(),
                    jsonb_build_object('message','기존 안내','recipients',jsonb_build_array(cast(? as text))))
                """, id, owner.id());
        at(end.minusSeconds(1));
        assertThat(notices.received(owner.id(), target, null, 5)).hasSize(1);
        assertThat(history.recent(target, 100)).extracting(OperatorHistory.Event::message).contains("기존 안내");
        at(end);
        assertThat(notices.received(owner.id(), target, null, 5)).isEmpty();
        assertThat(history.recent(target, 100)).extracting(OperatorHistory.Event::message).doesNotContain("기존 안내");
        assertThat(count("select count(*) from progress_event where case_id=? and details->>'message'='기존 안내'"))
                .isOne();
    }

    /** 매칭 이력과 종결 신고가 각각 한 묶음을 넘더라도 하루치 정리에서 모두 처리한다. */
    @Test
    void drainsDailyBacklogAndRemovesReleasedReportReferences() {
        hired(true);
        var original = resolve(owner, Review.Action.NONE);
        var resolved = db.queryForObject("select resolved_at from abuse_report where id=?", Instant.class, original);
        db.update("""
                insert into progress_event(id, case_id, event_type, visibility, occurred_at, details)
                select gen_random_uuid(), ?, 'INTERNAL_MEMO', 'OPERATOR_ONLY', now(), '{"message":"상담"}'
                from generate_series(1, 103)
                """, id);
        db.update("""
                insert into abuse_report(id, reporter_id, request_id, report_no, category, report_type,
                    target_account_id, target_case_id, target_round_id, status, reason, reported_snapshot,
                    handled_by, action_level, resolution, reporter_reply, created_at, resolved_at)
                select gen_random_uuid(), reporter_id, gen_random_uuid(), '1900-' || (1000 + n), category,
                    report_type, target_account_id, target_case_id, target_round_id, status, reason,
                    reported_snapshot, handled_by, action_level, resolution, reporter_reply, created_at, resolved_at
                from abuse_report cross join generate_series(1, 102) n where id=?
                """, original);
        at(resolved.plus(Duration.ofDays(30)));
        scheduler.expireDaily();
        assertThat(count("select count(*) from progress_event where case_id=? and details->>'message' is not null"))
                .isZero();
        assertThat(count("select count(*) from abuse_report where target_case_id=? and erased_at is not null"))
                .isEqualTo(103);
        assertThat(count("select count(*) from match_case where id=?")).isOne();

        at(resolved.plus(Duration.ofDays(90)));
        scheduler.expireDaily();
        assertThat(count("select count(*) from abuse_report where target_case_id=?")).isZero();
        assertThat(count("select count(*) from match_case where id=?")).isZero();
    }

    /** 기한 직전과 정각을 재현한다. */
    private void at(Instant time) {
        doReturn(time).when(clock).instant();
    }

    /** 실제 양쪽 동의, 면접 진행, 채용 보고 및 확인을 거친다. */
    private Instant hired(boolean close) {
        held();
        reports.report(owner, id, hire(close));
        decisions.respond(instructor(), id, Hiring.Answer.CONFIRM);
        return db.queryForObject("select hiring_confirmed_at from match_case where id=?", Instant.class, id);
    }

    /** 배치가 늦어도 정각부터 양쪽 열람은 거절하고 종료 이력은 한 번만 쓴다. */
    @Test
    void expiresAtSevenDaysBeforeCleanup() {
        var end = hired(false).plus(Duration.ofDays(7));
        at(end.minusSeconds(1));
        assertThat(disclosure.status(owner, id).viewableUntil()).isEqualTo(end);
        assertThat(information.read(owner, id)).isNotNull();
        retention.expire();
        assertThat(active()).isEqualTo(2);
        at(end);
        for (var actor : List.of(owner, instructor())) {
            var status = disclosure.status(actor, id);
            assertThat(status.canViewCounterpart()).isFalse();
            assertThat(status.bothConsented()).isFalse();
            assertThat(status.disclosureVersion()).isNull();
            assertThat(status.venueRevision()).isNull();
            assertThatThrownBy(() -> information.read(actor, id))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND));
        }
        retention.expire();
        retention.expire();
        assertThat(active()).isZero();
        assertThat(disclosure.status(instructor(), id).canViewCounterpart()).isFalse();
        assertThat(count("select count(*) from disclosure_consent where case_id=? and end_reason='MATCH_CLOSED'"))
                .isEqualTo(2);
        assertThat(count("select count(*) from interview where case_id=? and venue is not null")).isZero();
    }

    /** 무응답 자동 확정은 늦게 실행해도 원래 기한으로 계산한다. */
    @Test
    void delayedAutomaticConfirmationDoesNotExtendDisclosure() {
        held();
        reports.report(owner, id, hire(false));
        var due = db.queryForObject("select hiring_confirm_due_at from match_case where id=?", Instant.class, id);
        var until = due.plus(Duration.ofDays(7));
        at(until.minusSeconds(1));
        assertThat(disclosure.status(instructor(), id).viewableUntil()).isEqualTo(until);
        at(until);
        assertThat(disclosure.status(instructor(), id).canViewCounterpart()).isFalse();
        assertThatThrownBy(() -> information.read(owner, id)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND));
        deadlines.check(id);
        assertThat(disclosure.status(owner, id).canViewCounterpart()).isFalse();
        retention.expire();
        assertThat(active()).isZero();
    }

    /** 30일부터 접수할 때 옛 조건을 복사하지 않으며, 조사 중인 기존 신고의 증빙은 그대로 유지한다. */
    @Test
    void acceptsMinimalReportUntilDayNinety() {
        var end = hired(false);
        var earlier = submit(owner);
        at(end.plus(Duration.ofDays(30)).minusSeconds(1));
        retention.expire();
        assertThat(count("select count(*) from match_round where case_id=? and snapshot->>'erased' is null")).isOne();
        at(end.plus(Duration.ofDays(30)));
        var later = submit(instructor());
        assertThat(db.queryForObject("select reported_snapshot->>'erased' from abuse_report where id=?",
                String.class, later)).isEqualTo("true");
        retention.expire();
        assertThat(count("select count(*) from match_round where case_id=? and snapshot='{\"erased\":true}'")).isOne();
        at(end.plus(Duration.ofDays(90)).minusSeconds(1));
        assertThat(interviews.reportTargets(owner, null, 20).items()).hasSize(1);
        at(end.plus(Duration.ofDays(90)));
        assertThat(interviews.reportTargets(owner, null, 20).items()).isEmpty();
        assertThatThrownBy(() -> submit(owner)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ReportError.REPORT_PERIOD_ENDED));
        var outsider = new CurrentUser(member("OWNER"), "OWNER");
        assertThatThrownBy(() -> submit(outsider)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND));
        reportRetention.expire();
        retention.expireResults(null);
        assertThat(db.queryForObject("select reported_snapshot->>'jobVersion' from abuse_report where id=?",
                Integer.class, earlier)).isNotNull();
    }

    /** 파기 후 다음 접수 번호는 기존 최고 번호보다 크며 아직 심사 중인 신고는 건드리지 않는다. */
    @Test
    void resolvesThenMasksAndDeletesWithoutReusingNumber() {
        var report = resolve(owner, Review.Action.WARNING);
        var ended = db.queryForObject("select resolved_at from abuse_report where id=?", Instant.class, report);
        var oldNumber = number(report);
        at(ended.plus(Duration.ofDays(30)).minusSeconds(1));
        reportRetention.expire();
        assertThat(db.queryForObject("select internal_note from abuse_report where id=?", String.class, report))
                .isEqualTo("내부 메모");
        at(ended.plus(Duration.ofDays(30)));
        reportRetention.expire();
        assertThat(db.queryForObject("""
                select erased_at is not null and reason='파기됨' and resolution='파기됨' and reporter_reply='파기됨'
                    and internal_note is null and reported_snapshot='{"erased":true}' from abuse_report where id=?
                """, Boolean.class, report)).isTrue();
        assertThat(db.queryForObject("select reason from account_sanction where report_id=?", String.class, report))
                .isEqualTo("파기됨");
        at(ended.plus(Duration.ofDays(90)));
        reportRetention.expire();
        assertThat(db.queryForObject("select count(*) from abuse_report where id=?", Integer.class, report)).isZero();
        // 같은 연도에 다시 접수해도 이미 지운 신고 번호를 재사용하지 않는다.
        at(ended);
        assertThat(number(submit(owner))).isGreaterThan(oldNumber);
    }

    /** 무기한 정지는 원문 파기 뒤에도 해제 결정을 받기 전까지 효력을 유지한다. */
    @Test
    void keepsIndefiniteSuspensionWithoutOriginalContent() {
        var report = resolve(owner, Review.Action.SUSPEND_INDEFINITE);
        at(clock.instant().plus(Duration.ofDays(100)));
        reportRetention.expire();
        assertThat(db.queryForObject("""
                select count(*) from account_sanction s join abuse_report r on r.id=s.report_id
                where s.report_id=? and s.ends_at is null and s.revoked_at is null
                    and r.erased_at is not null and s.reason='파기됨'
                """, Integer.class, report)).isOne();
        assertThat(state(teacher)).isEqualTo("SUSPENDED");
    }

    /** 재추천 전 회차의 신고 기한이 지나도 현재 추천·면접과 조건에는 영향을 주지 않는다. */
    @Test
    void reopeningDoesNotRestartPreviousReportWindow() {
        var old = interviews.reportTargets(owner, null, 20).items().getFirst();
        confirmInterview();
        var excluded = profiles.exclude(instructor(), "은하미술", "4719000000", null);
        var cancelled = db.queryForObject("select closed_at from match_case where id=?", Instant.class, id);
        profiles.remove(instructor(), excluded.id());
        var profile = profiles.get(instructor());
        profiles.save(instructor(), profile.conditionVersion(), profile.updatedAt(), conditions(31500), null, null);
        assertThat(match(job)).isEqualTo(id);
        assertThat(db.queryForObject("select archived_at from match_round where id=?", Instant.class,
                old.roundId())).isEqualTo(cancelled);
        at(cancelled.plus(Duration.ofDays(90)));
        retention.expire();
        assertThat(interviews.reportTargets(owner, null, 20).items()).singleElement()
                .satisfies(target -> assertThat(target.roundId()).isNotEqualTo(old.roundId()));
        retention.expireResults(null);
        assertThat(count("select count(*) from match_round where case_id=?")).isOne();
        assertThat(count("select count(*) from match_round where case_id=? and snapshot->>'erased' is null")).isOne();
    }

    /** 공고 재개 시 같은 강사를 다시 채용 대상으로 추천하지 않도록 최소 조합과 결과를 둔다. */
    @Test
    void openJobStillRemembersFinalHiring() {
        var end = hired(false);
        at(end.plus(Duration.ofDays(90)));
        retention.expire();
        retention.expireResults(null);
        assertThat(count("select count(*) from match_case where id=? and close_reason='HIRED'")).isOne();
        assertThat(count("select count(*) from progress_event where case_id=?")).isZero();
        assertThat(count("select count(*) from match_round where case_id=? and owner_intent is null")).isOne();
        assertThat(count("select count(*) from interview_slot where case_id=?")).isZero();
    }

    /** 연도와 구분된 번호 부분을 읽는다. */
    private int number(UUID report) {
        return db.queryForObject("select cast(substring(report_no from 6) as int) from abuse_report where id=?",
                Integer.class, report);
    }

    /** 공고까지 종료되고 신고도 없는 매칭은 90일 후 관련 참조를 역순으로 정리한다. */
    @Test
    void removesClosedMatchAndRelatedScheduleOnlyWhenEligible() {
        var end = hired(true);
        at(end.plus(Duration.ofDays(90)));
        retention.expire();
        retention.expireResults(null);
        retention.expireResults(null);
        assertThat(count("select count(*) from match_case where id=?")).isZero();
        assertThat(count("select count(*) from notification where case_id=?")).isZero();
        assertThat(count("select count(*) from interview_slot where case_id=?")).isZero();
        assertThat(count("select count(*) from match_round where case_id=?")).isZero();
    }
}
