package baton.batonback.matching.application.command;

import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.application.port.CandidateHandles;
import baton.batonback.matching.application.query.Candidate;
import baton.batonback.matching.application.query.CandidateSelection;
import baton.batonback.matching.domain.matchcase.MatchCase;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import baton.batonback.matching.domain.operation.OperatorRecommendation;
import baton.batonback.matching.domain.operation.OperatorRecommendation.Receipt;
import baton.batonback.matching.domain.operation.OperatorRecommendations;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.notification.api.MatchNotifications;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 한 건의 추천, 회차, 이력과 양쪽 알림을 독립된 한 트랜잭션으로 처리한다. */
@Service
@RequiredArgsConstructor
public class RecommendOne {

    private final RecommendationJobs jobs;
    private final RecommendationInstructors instructors;
    private final CandidateSelection selection;
    private final MatchRepository matches;
    private final MatchNotifications notifications;
    private final CandidateHandles handles;
    private final OperatorRecommendations requests;
    private final AuditTrail audit;
    private final Clock clock;

    @Value("${baton.matching.response-period:PT48H}")
    private Duration period;

    /** 공고 공유 잠금 → 프로필 → 기존 매칭 순서로 잠근다. 다른 공고와 강사의 진행은 막지 않는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean save(Candidate candidate, int capacity) {
        var instructor = candidate.instructor().id();
        var job = candidate.job().id();
        if (!jobs.share(job) || !instructors.lock(instructor)) return false;
        var prior = matches.lock(job, instructor);
        var checked = selection.recheck(candidate).orElse(null);
        if (checked == null || matches.occupied(job) >= capacity) return false;

        return persist(checked, prior, null).isPresent();
    }

    /** 직접 추천도 공고 → 강사 → 매칭 잠금과 자격 검사를 거친다. 자동 추천 정원만 적용하지 않는다. */
    @Transactional
    public Receipt send(CurrentUser user, OperatorRecommendation request) {
        var actor = user.require("OPERATOR");
        // 최초 응답이 유실된 경우에는 후보 번호 만료나 이미 열린 회차보다 기존 요청을 먼저 확인한다.
        var previous = requests.previous(actor, request);
        if (previous.isPresent()) return previous.get();

        var job = request.jobId();
        var instructor = handles.resolve(actor, job, request.candidateId())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        if (!jobs.share(job) || !instructors.lock(instructor)) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        var prior = matches.lock(job, instructor);
        var checked = selection.current(job, instructor, clock.instant())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));
        request.requireVersions(checked.job().version(), checked.instructor().version());
        if (!checked.comparison().eligible()) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        var next = persist(checked, prior, actor)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.STATE_CONFLICT));
        requests.record(actor, request, next);
        audit.record(new AuditTrail.Event(actor, AuditTrail.Target.MATCH_CASE, next.match().id(),
                AuditTrail.Action.RECOMMEND, AuditTrail.Purpose.MATCH_MANAGEMENT, AuditTrail.Result.SUCCESS));
        return Receipt.from(next);
    }

    /** 두 경로가 같은 기한, 비교 사본, 회차 생성 규칙 및 양쪽 알림을 쓴다. */
    private Optional<MatchCase.Recommendation> persist(Candidate checked, Optional<MatchCase> prior, UUID operator) {
        var job = checked.job().id();
        var instructor = checked.instructor().id();
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (!now.isBefore(checked.job().closesAt())) return Optional.empty();
        var window = ResponseWindow.start(now, checked.job().closesAt(), period);
        var snapshot = RankedCandidate.snapshot(checked);
        // 같은 조합은 프로필 잠금으로 직렬화된다. 새 번호가 다른 조합과 겹치면 번호만 다시 뽑는다.
        for (int attempt = 0; attempt < 5; attempt++) {
            var match = prior.orElseGet(() -> MatchCase.begin(job, checked.owner(), instructor,
                    ThreadLocalRandom.current().nextInt(100000, 1000000), now));
            var next = match.recommend(checked.job().version(), checked.instructor().version(), snapshot,
                    checked.comparison().grade().orElseThrow(), window);
            if (matches.save(next, prior.isEmpty(), operator)) {
                notifications.recommended(match.id(), next.round().id(), match.owner(), instructor, now, window.emailAt());
                return Optional.of(next);
            }
        }
        return Optional.empty();
    }
}
