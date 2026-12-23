package baton.batonback.matching.application.command;

import baton.batonback.matching.application.port.InterviewDeadlines;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 면접 후보 만료, 결과 기록 안내와 채용 무응답 확정을 함께 점검한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class InterviewDeadlineSweep {

    private static final int PAGE_SIZE = 100;
    private final InterviewDeadlines deadlines;
    private final InterviewProposals proposals;
    private final HiringDeadlines hiring;
    private final Clock clock;

    /** 전체 점검은 한 서버가 맡고 개별 면접은 독립적으로 커밋한다. */
    @Transactional
    public void run() {
        if (!deadlines.tryStart()) return;
        var cutoff = clock.instant();
        checkSlots(cutoff);
        checkHiring(cutoff, hiring.reminderCutoff(cutoff));
    }

    /** 면접 후보의 만료를 100개씩 확인한다. */
    private void checkSlots(Instant cutoff) {
        UUID after = null;
        while (true) {
            var page = deadlines.due(cutoff, after, PAGE_SIZE);
            for (var target : page) {
                try {
                    proposals.checkExpiry(target.caseId(), target.version());
                } catch (RuntimeException failure) {
                    // 실패한 면접만 다음 주기에 다시 처리한다. 장소와 회원 번호는 로그에 남기지 않는다.
                    log.warn("면접 후보 만료 점검 실패. 다음 주기에 재시도합니다. 유형={}",
                            failure.getClass().getSimpleName());
                }
            }
            if (page.size() < PAGE_SIZE) return;
            after = page.getLast().caseId();
        }
    }

    /** 결과가 바뀌거나 처리에 실패한 건도 그 뒤의 점검을 막지 않는다. */
    private void checkHiring(Instant cutoff, Instant remindBefore) {
        UUID after = null;
        while (true) {
            var page = deadlines.hiringDue(cutoff, remindBefore, after, PAGE_SIZE);
            for (var id : page) {
                try {
                    hiring.check(id);
                } catch (RuntimeException failure) {
                    log.warn("채용 기한 점검 실패. 다음 주기에 재시도합니다. 유형={}", failure.getClass().getSimpleName());
                }
            }
            if (page.size() < PAGE_SIZE) return;
            after = page.getLast();
        }
    }
}
