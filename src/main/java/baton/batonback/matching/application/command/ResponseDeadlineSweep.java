package baton.batonback.matching.application.command;

import baton.batonback.matching.application.port.ResponseDeadlines;
import baton.batonback.matching.application.port.ResponseDeadlines.Target;
import baton.batonback.matching.domain.policy.ResponseWindow;
import baton.batonback.notification.api.MatchNotifications;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 기한 점검은 한 서버만 수행하며 개별 회차의 변경은 각각 커밋한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ResponseDeadlineSweep {

    private static final int PAGE_SIZE = 100;

    private final ResponseDeadlines deadlines;
    private final RecommendationResponses responses;
    private final MatchNotifications notifications;
    private final Clock clock;

    /** 시작 시각을 고정해 계속 추가되는 회차 때문에 작업이 끝나지 않는 상황을 막는다. */
    @Transactional
    public int run() {
        if (!deadlines.tryStart()) return 0;
        var cutoff = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var until = cutoff.plus(ResponseWindow.REMINDER_LEAD);
        int count = 0;
        Target last = null;
        while (true) {
            var page = deadlines.due(until, last, PAGE_SIZE);
            count += process(page, cutoff);
            if (page.size() < PAGE_SIZE) return count;
            last = page.getLast();
        }
    }

    /** 안내한 매칭을 매분 잠그지 않도록 한 번에 확인한다. 만료는 안내 여부와 무관하게 처리한다. */
    private int process(List<Target> page, Instant cutoff) {
        var targets = page.stream().filter(target -> !target.expiresAt().isAfter(cutoff)
                || ResponseWindow.reminderDue(target.sentAt(), target.expiresAt(), cutoff)).toList();
        var reminded = notifications.reminded(targets.stream()
                .filter(target -> target.expiresAt().isAfter(cutoff)).map(Target::roundId).toList());
        int count = 0;
        for (var target : targets) {
            if (reminded.contains(target.roundId())) continue;
            try {
                if (responses.checkDeadline(target.caseId(), target.roundId())) count++;
            } catch (RuntimeException failure) {
                // 원문에 회원 정보가 포함될 수 있다. 실패한 회차는 다음 주기에 다시 선택된다.
                log.warn("추천 기한 점검 실패. 다음 주기에 재시도합니다. 유형={}", failure.getClass().getSimpleName());
            }
        }
        return count;
    }
}
