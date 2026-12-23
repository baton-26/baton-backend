package baton.batonback.account.application.command;

import baton.batonback.account.api.AccountMeasures;
import baton.batonback.account.api.AccountRestricted;
import baton.batonback.account.api.SuspensionQuery;
import baton.batonback.account.application.port.AccountStates;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.AccountStatus;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 회원 상태 전환과 그에 따른 이용 제한을 함께 커밋한다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MemberRestrictions implements AccountMeasures {

    private final AccountStates states;
    private final SuspensionQuery suspensions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 탈퇴 후에도 신고의 결론과 기록은 보존할 수 있다. */
    @Override
    public boolean lock(UUID member) {
        return !states.lock(member).withdrawn();
    }

    /** 새 정지 기록은 기존 정지와 겹칠 수 있지만 상태 변경은 한 번만 처리한다. */
    @Override
    public void suspend(UUID member, UUID actor) {
        var before = states.lock(member);
        var next = before.suspend();
        if (before == next) return;
        states.save(next, clock.instant());
        events.publishEvent(new AccountRestricted(member, next.role() == AccountRole.OWNER,
                actor, AccountRestricted.Reason.SUSPENSION));
    }

    /** 보호 요청의 만료 검사와 운영자의 조기 해제에서 같은 조건을 적용한다. */
    @Override
    @Transactional
    public void resumeIfEligible(UUID member) {
        var current = states.lock(member);
        if (current.status() != AccountStatus.SUSPENDED) return;
        var now = clock.instant();
        var next = current.resume(suspensions.completed(member, now));
        if (current != next) states.save(next, now);
    }
}
