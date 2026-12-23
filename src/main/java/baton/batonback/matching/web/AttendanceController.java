package baton.batonback.matching.web;

import baton.batonback.matching.application.command.InterviewAttendance;
import baton.batonback.matching.domain.matchcase.Attendance;
import baton.batonback.platform.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 학원 원장의 기록과 권한 있는 운영자의 대리 기록을 구분한다. */
@RestController
@RequiredArgsConstructor
class AttendanceController {

    private final InterviewAttendance service;

    /** 화면에 표시된 확정 일정을 지목해야 한다. */
    record Request(@NotNull @Positive Integer scheduleVersion, @NotNull UUID slotId,
            @NotNull Attendance.Status status, Attendance.Reason reason, Attendance.Next next) {

        /** 사유와 후속 조치의 조합은 도메인에서 검사한다. */
        Attendance value() {
            return new Attendance(scheduleVersion, slotId, status, reason, next);
        }
    }

    /** 해당 공고의 원장이 실제 진행 여부를 제출한다. */
    @PostMapping("/api/v1/interviews/{id}/attendance")
    InterviewAttendance.Result record(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Request body) {
        user.require("OWNER");
        return service.record(user, id, body.value());
    }

    /** 운영자는 원장의 계정으로 바꾸지 않고 자신의 ID로 처리한다. */
    @PostMapping("/api/v1/admin/interviews/{id}/attendance")
    InterviewAttendance.Result recordForOwner(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id,
            @Valid @RequestBody Request body) {
        user.require("OPERATOR");
        return service.record(user, id, body.value());
    }
}
