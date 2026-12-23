package baton.batonback.matching.application.command;

import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.Disclosures;
import baton.batonback.matching.domain.matchcase.MatchCase;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 기존 일정·정보·자격이 달라지는 트랜잭션 안에서만 동의를 종료한다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class DisclosureEndings {

    private final Disclosures disclosures;
    private final AuditTrail audit;

    /** 호출자가 해당 매칭을 잠근 상태에서 유효한 동의에만 사유와 감사 기록을 남긴다. */
    public void end(MatchCase match, UUID actor, End reason, Instant now) {
        for (var consent : match.ending(disclosures.lockActive(match.id()), reason, actor)) {
            disclosures.end(consent.id(), reason, now);
            audit.record(new AuditTrail.Event(actor, AuditTrail.Target.DISCLOSURE_CONSENT, consent.id(),
                    AuditTrail.Action.END_CONSENT, AuditTrail.Purpose.INTERVIEW_DISCLOSURE, AuditTrail.Result.SUCCESS));
        }
    }
}
