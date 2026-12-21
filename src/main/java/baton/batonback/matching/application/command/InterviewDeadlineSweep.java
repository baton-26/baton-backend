package baton.batonback.matching.application.command;

import baton.batonback.matching.application.port.InterviewDeadlines;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 확정하지 못한 면접에 새 후보가 필요함을 원장에게 알린다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class InterviewDeadlineSweep {

    private static final int PAGE_SIZE = 100;
    private final InterviewDeadlines deadlines;
    private final InterviewProposals proposals;
    private final Clock clock;

    /** 전체 점검은 한 서버가 맡고 개별 면접은 독립적으로 커밋한다. */
    @Transactional
    public void run() {
        if (!deadlines.tryStart()) return;
        var cutoff = clock.instant();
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
}
