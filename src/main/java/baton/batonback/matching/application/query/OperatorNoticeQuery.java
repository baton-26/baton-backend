package baton.batonback.matching.application.query;

import baton.batonback.job.api.OperatorJobs;
import baton.batonback.matching.application.query.OperatorNoticeViews.Notice;
import baton.batonback.matching.domain.operation.OperatorNote.Target;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 알림을 누른 회원의 현재 자격과 작성 시점의 수신 기록을 모두 확인한다. */
@Service
@RequiredArgsConstructor
public class OperatorNoticeQuery {

    private final OperatorJobs jobs;
    private final InterviewViews interviews;
    private final InterviewAccess access;
    private final OperatorNoticeViews notices;
    private final Clock clock;

    /** 안내 번호나 다른 사람의 알림을 알아도 열람 권한이 생기지 않는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Slice<Notice> list(CurrentUser user, Target target, UUID cursor, int size) {
        if (!"OWNER".equals(user.role())) user.require("INSTRUCTOR");
        int limit = Slice.limit(size);
        if (!allowed(user, target)) throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        return Slice.from(notices.received(user.id(), target, cursor, limit), size, Notice::id);
    }

    /** 공고는 소유 원장만, 매칭은 소유권과 차단·제외·제재를 통과한 당사자만 볼 수 있다. */
    private boolean allowed(CurrentUser user, Target target) {
        if (target.jobRequestId() != null) {
            return "OWNER".equals(user.role()) && jobs.ownerOfPublished(target.id()).filter(user.id()::equals).isPresent();
        }
        var pair = interviews.parties(target.id()).orElse(null);
        if (pair == null || (!user.id().equals(pair.owner()) && !user.id().equals(pair.instructor()))) return false;
        var permission = access.schedules(user.id(), List.of(pair), clock.instant()).get(target.id());
        return permission != null && !permission.underReview();
    }
}
