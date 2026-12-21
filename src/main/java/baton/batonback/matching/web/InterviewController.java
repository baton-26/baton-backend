package baton.batonback.matching.web;

import baton.batonback.matching.application.command.InterviewDecisions;
import baton.batonback.matching.application.command.InterviewProposals;
import baton.batonback.matching.application.query.InterviewQuery;
import baton.batonback.matching.application.query.InterviewResult.Detail;
import baton.batonback.matching.application.query.InterviewResult.Summary;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Time;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 면접이 성사된 당사자의 일정 조회와 원장의 후보 제시를 처리한다. */
@RestController
@RequestMapping("/api/v1/interviews")
@RequiredArgsConstructor
class InterviewController {

    private final InterviewQuery query;
    private final InterviewProposals proposals;
    private final InterviewDecisions decisions;

    /** 화면에서 본 회차와 서버가 발급한 후보 ID다. */
    record Choice(@NotNull @Positive Integer scheduleVersion, @NotNull UUID slotId) {}

    /** 새 후보를 요청할 현재 회차다. */
    record Round(@NotNull @Positive Integer scheduleVersion) {}

    /** 강사가 한 후보를 선택해 원장의 확인을 기다린다. */
    @PostMapping("/{id}/select-slot")
    InterviewDecisions.Result select(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Choice body) {
        return decisions.select(user, id, body.scheduleVersion(), body.slotId());
    }

    /** 해당 원장이 강사가 선택한 현재 회차의 후보를 최종 확인한다. */
    @PostMapping("/{id}/confirm")
    InterviewDecisions.Result confirm(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Choice body) {
        return decisions.confirm(user, id, body.scheduleVersion(), body.slotId());
    }

    /** 어느 시간도 맞지 않는 강사가 다른 후보를 요청한다. */
    @PostMapping("/{id}/request-slots")
    InterviewDecisions.Result requestOthers(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Round body) {
        return decisions.requestOthers(user, id, body.scheduleVersion());
    }

    /** 한 후보의 시작과 종료는 시간대가 포함된 시각으로 받는다. */
    record Interval(@NotNull Instant startAt, @NotNull Instant endAt) {}

    /** 원장이 보고 있던 일정 회차와 세 후보, 선택 입력한 장소다. */
    record Proposal(@NotNull @Positive Integer scheduleVersion,
            @NotNull @Size(min = 3, max = 3) List<@NotNull @Valid Interval> slots, String venue) {

        /** 요청 본문의 장소가 로그에 남지 않도록 한다. */
        @Override
        public String toString() {
            return "Proposal[가림]";
        }
    }

    /** 현재 본인에게 허용된 면접 목록을 조회한다. */
    @GetMapping
    Slice<Summary> list(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return query.list(user, cursor, size);
    }

    /** 면접 ID는 이미 성사된 매칭의 ID다. */
    @GetMapping("/{id}")
    Detail detail(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return query.detail(user, id);
    }

    /** 후보가 남아 있는 동안에는 같은 요청의 재전송만 허용한다. */
    @PostMapping("/{id}/slots")
    @ResponseStatus(HttpStatus.CREATED)
    InterviewProposals.Result propose(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Proposal body) {
        var times = body.slots().stream().map(slot -> new Time(slot.startAt(), slot.endAt())).toList();
        return proposals.propose(user, id, body.scheduleVersion(), times, body.venue());
    }
}
