package baton.batonback.matching.application.listener;

import baton.batonback.academy.api.AcademyChanged;
import baton.batonback.account.api.InstructorContactChanged;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.matching.application.command.DisclosureEndings;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.Disclosures;
import baton.batonback.matching.domain.matchcase.MatchRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 학원과 회원의 원본 정보가 바뀌는 트랜잭션에서 영향받는 매칭만 잠근다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class DisclosureChangeListener {

    private final Disclosures disclosures;
    private final MatchRepository matches;
    private final RecommendationJobs jobs;
    private final DisclosureEndings endings;
    private final Clock clock;

    /** 프로필 저장과 별도로 강사 본인의 성명·연락처를 바꿀 때 동의를 종료한다. */
    @EventListener
    public void changed(InstructorContactChanged event) {
        for (var id : disclosures.casesForInstructor(event.instructorId())) {
            var match = matches.lockCurrent(id).orElseThrow().match();
            endings.end(match, event.instructorId(), End.INFO_CHANGED, clock.instant().truncatedTo(ChronoUnit.MICROS));
        }
    }

    /** 학원 제외가 함께 발생하면 그 처리를 먼저 하고, 남은 동의만 재검사한다. */
    @EventListener
    @Order(10)
    public void changed(AcademyChanged event) {
        if (!event.needsReverification() && !event.disclosureChanged()) return;
        var reason = event.needsReverification() ? End.REVERIFICATION : End.INFO_CHANGED;
        for (var id : disclosures.casesForJobs(jobs.jobsOf(event.academyId()))) {
            var match = matches.lockCurrent(id).orElseThrow().match();
            endings.end(match, match.owner(), reason, clock.instant().truncatedTo(ChronoUnit.MICROS));
        }
    }
}
