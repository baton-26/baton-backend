package baton.batonback.safety.application.command;

import baton.batonback.notification.api.ExpiredNotifications;
import baton.batonback.safety.api.ReportRetention;
import baton.batonback.safety.application.port.ReportCleanup;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 원문과 최소 처리 이력의 만료 기준을 분리한다. */
@Service
@RequiredArgsConstructor
public class ReportExpiry implements ReportRetention {

    private final ReportCleanup reports;
    private final ExpiredNotifications notifications;
    private final Clock clock;

    /** 장기 정지 중에는 최소 근거만 유지하며, 신고 번호 순번은 삭제 대상에서 제외한다. */
    @Override
    @Transactional
    public void expire() {
        var now = clock.instant();
        reports.eraseContent(now.minus(Duration.ofDays(30)), now);
        var ids = reports.lockExpired(now.minus(Duration.ofDays(90)));
        if (ids.isEmpty()) return;
        notifications.reports(ids);
        reports.delete(ids);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public Set<UUID> retainedCases(List<UUID> cases) {
        return cases.isEmpty() ? Set.of() : reports.retainedCases(cases);
    }
}
