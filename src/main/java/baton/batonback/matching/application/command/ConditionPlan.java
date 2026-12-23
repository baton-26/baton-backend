package baton.batonback.matching.application.command;

import baton.batonback.matching.application.query.Candidate;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import baton.batonback.matching.domain.matchcase.MatchCase.Current;
import baton.batonback.matching.domain.policy.ConditionImpact.Action;
import baton.batonback.matching.domain.policy.ConditionImpact;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 저장 시 같은 대상으로 판단했는지 검사하기 위한 내부 계획이다. 응답으로 직접 반환하지 않는다. */
record ConditionPlan(String confirmation, List<Item> items, Instant at) {

    /** 상대의 응답과 내부 식별자를 외부에 제공하지 않고 해당 회차에만 변경을 적용한다. */
    record Item(Current current, Candidate before, Candidate after, InterviewSchedule schedule,
            ConditionImpact impact, boolean restricted) {

        /** 화면에서 확인한 번호다. */
        int number() {
            return current.match().number();
        }

        /** 저장 시점에 다시 정해지는 기한과 상대의 비공개 응답은 비교값에 넣지 않는다. */
        Key key(Instant at) {
            var seen = schedule == null ? null : new InterviewSchedule.Seen(
                    schedule.version(), schedule.state(), schedule.effectiveSelection(at));
            var slots = schedule == null ? List.<UUID>of()
                    : schedule.slots().stream().map(InterviewSchedule.Slot::id).toList();
            return new Key(current.match().id(), current.roundId(), current.expiresAt(),
                    before.job().version(), before.instructor().version(), before.job().closesAt(), seen, slots, impact.action(), restricted);
        }
    }

    /** 건수가 같아도 대상이나 일정이 달라지면 다시 확인하도록 한다. */
    record Key(UUID id, UUID round, Instant expiresAt, int jobVersion, int teacherVersion,
            Instant closesAt, InterviewSchedule.Seen schedule, List<UUID> slots, Action action, boolean restricted) {}

    /** 미리보기의 합계에서 이미 만료한 추천을 제외한다. */
    long count(Action action) {
        return items.stream().filter(item -> item.impact.action() == action).count();
    }

    /** 만료는 일반 만료 작업과 같은 방식으로 처리한다. */
    List<Item> visible() {
        return items.stream().filter(item -> item.impact.action() != Action.EXPIRE).toList();
    }
}
