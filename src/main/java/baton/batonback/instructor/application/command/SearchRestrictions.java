package baton.batonback.instructor.application.command;

import baton.batonback.account.api.AccountRestricted;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.InstructorRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 이용이 제한된 강사는 기존 조건을 보존하고 구직만 멈춘다. */
@Component
@RequiredArgsConstructor
class SearchRestrictions {

    private final InstructorRepository profiles;
    private final Clock clock;

    /** 프로필이 없는 회원에게는 빈 행을 새로 만들지 않는다. */
    @EventListener
    @Order(10)
    @Transactional(propagation = Propagation.MANDATORY)
    public void pause(AccountRestricted restriction) {
        if (restriction.owner()) return;
        profiles.lockExisting(restriction.member()).ifPresent(current -> {
            var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            var next = current.search(InstructorProfile.Status.PAUSED, now);
            if (current != next) profiles.save(current, next);
        });
    }
}
