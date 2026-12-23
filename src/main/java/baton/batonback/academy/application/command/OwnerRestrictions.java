package baton.batonback.academy.application.command;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.academy.api.OwnerRestricted;
import baton.batonback.account.api.AccountRestricted;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 학원 식별 정보와 제재 사유는 공유하지 않고 소속 공고 정리만 요청한다. */
@Component
@RequiredArgsConstructor
class OwnerRestrictions {

    private final OwnedAcademies academies;
    private final ApplicationEventPublisher events;

    /** 매칭을 잠그기 전에 해당 원장의 전체 공고부터 잠근다. */
    @EventListener
    @Order(10)
    public void restrict(AccountRestricted restriction) {
        if (!restriction.owner()) return;
        events.publishEvent(new OwnerRestricted(academies.idsOf(restriction.member()),
                restriction.actor(), restriction.withdrawn()));
    }
}
