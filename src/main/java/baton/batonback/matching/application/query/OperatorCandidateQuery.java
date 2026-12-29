package baton.batonback.matching.application.query;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.application.port.CandidateHandles;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Offer;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot.Preference;
import baton.batonback.matching.domain.policy.ConditionMatch.Difference;
import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 운영자가 승인된 공고의 익명 후보를 한 시점에서 비교한다. 추천 회차를 만들지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.REPEATABLE_READ)
public class OperatorCandidateQuery {

    private static final int BATCH = 100;
    private final CandidateSelection selection;
    private final CandidateHandles handles;
    private final AuditTrail audit;
    private final Clock clock;

    @Value("${baton.matching.response-period:PT48H}")
    private Duration period;

    /** 후보 ID는 운영자·공고별 임시 번호다. 추천 불가 시 등급과 예상 기한은 없다. */
    public record Summary(UUID candidateId, String alias, int careerMonths, int jobVersion, int instructorVersion,
            boolean recommendable, Grade grade, List<Difference> differences, Instant expectedExpiresAt) {}

    /** 회원, 학원 번호와 자유 입력 문구를 포함할 수 없는 조건 DTO만 공개한다. */
    public record Detail(Summary summary, Offer offer, Preference preference) {}

    /** 필터를 통과한 항목을 하나 더 찾은 뒤 마지막으로 화면에 보인 후보의 임시 번호를 커서로 쓴다. */
    public Slice<Summary> list(CurrentUser user, UUID job, UUID cursor, int size) {
        var operator = user.require("OPERATOR");
        int limit = Slice.limit(size);
        var now = clock.instant();
        var after = cursor == null ? null : handles.resolve(operator, job, cursor)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.REQUEST_INVALID));
        var rows = new ArrayList<Candidate>();
        do {
            var page = selection.comparisons(job, after, BATCH, now)
                    .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
            rows.addAll(page.candidates());
            after = page.next();
        } while (after != null && rows.size() < limit);

        var ids = rows.stream().limit(size).map(c -> c.instructor().id()).toList();
        var issued = handles.issue(operator, job, ids);
        var items = new ArrayList<Summary>();
        for (int i = 0; i < issued.size(); i++) {
            items.add(summary(rows.get(i), issued.get(i), now));
        }
        recordView(operator, job);
        return new Slice<>(List.copyOf(items), rows.size() > size ? issued.getLast().toString() : null);
    }

    /** 번호가 유효해도 비교 전에 차단·제외·재추천 제한과 최신 상태를 다시 읽는다. */
    public Detail detail(CurrentUser user, UUID job, UUID candidateId) {
        var operator = user.require("OPERATOR");
        var now = clock.instant();
        var candidate = handles.resolve(operator, job, candidateId)
                .flatMap(instructor -> selection.current(job, instructor, now))
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        recordView(operator, job);
        return new Detail(summary(candidate, candidateId, now),
                Candidate.offer(candidate.job()), Candidate.preference(candidate.instructor()));
    }

    /** 실제 전송과 같은 야간 발송 제한 및 모집 마감 시각을 반영한다. */
    private Summary summary(Candidate candidate, UUID id, Instant now) {
        var match = candidate.comparison();
        var expires = match.eligible() ? ResponseWindow.start(now, candidate.job().closesAt(), period).expiresAt() : null;
        return new Summary(id, "강사 " + id.toString().substring(0, 8), candidate.instructor().career(),
                candidate.job().version(), candidate.instructor().version(), match.eligible(),
                match.grade().orElse(null), match.differences(), expires);
    }

    /** 감사 기록에는 열람한 공고와 처리자만 보존한다. */
    private void recordView(UUID operator, UUID job) {
        audit.record(new AuditTrail.Event(operator, AuditTrail.Target.JOB_REQUEST, job, AuditTrail.Action.VIEW_PRIVATE,
                AuditTrail.Purpose.MATCH_MANAGEMENT, AuditTrail.Result.SUCCESS));
    }
}
