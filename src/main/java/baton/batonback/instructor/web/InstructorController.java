package baton.batonback.instructor.web;

import baton.batonback.instructor.application.command.ProfileService;
import baton.batonback.instructor.domain.ExcludedAcademy;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.Preferences;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 강사 한 명의 비공개 프로필 관리 API다. 회원 번호를 요청에서 받지 않는다. */
@RestController
@RequestMapping("/api/v1/instructors/me")
@RequiredArgsConstructor
class InstructorController {

    private final ProfileService service;

    /** 아직 작성하지 않았다면 버전 0의 빈 초안을 반환한다. */
    @GetMapping("/profile")
    ProfileView get(@AuthenticationPrincipal CurrentUser user) {
        return view(service.get(user));
    }

    /** 전체 조건을 한 번에 저장한다. */
    @PutMapping("/profile")
    ProfileView save(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Edit input) {
        return view(service.save(user, input.conditionVersion(), input.updatedAt(), input.preferences(),
                input.intro(), input.scheduleNote(), input.confirmation()));
    }

    /** 구직 시작과 중지를 처리한다. */
    @PutMapping("/search-status")
    ProfileView search(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Search input) {
        return view(service.search(user, input.conditionVersion(), input.updatedAt(), input.searchStatus()));
    }

    /** 제외한 학원과 지역은 강사 본인에게만 보여 준다. */
    @GetMapping("/excluded-academies")
    Slice<ExcludedAcademy> exclusions(@AuthenticationPrincipal CurrentUser user,
            @RequestParam(required = false) UUID cursor, @RequestParam(defaultValue = "10") int size) {
        return service.excluded(user, cursor, size);
    }

    /** 일치하는 학원이 있어도 등록한 내용 외에 아무것도 알려 주지 않는다. */
    @PostMapping("/excluded-academies")
    @ResponseStatus(HttpStatus.CREATED)
    ExcludedAcademy exclude(@AuthenticationPrincipal CurrentUser user, @RequestBody Exclude input) {
        return service.exclude(user, input.academyName(), input.regionId(), input.phone());
    }

    /** 본인 제외 항목만 지운다. */
    @DeleteMapping("/excluded-academies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        service.remove(user, id);
    }

    /** 경력은 본인 입력이며 검증되지 않았음을 명시한다. */
    private ProfileView view(InstructorProfile profile) {
        return new ProfileView(profile.preferences(), profile.intro(), profile.scheduleNote(), profile.status(),
                profile.conditionVersion(), profile.conditionChangedAt(), profile.completedAt(),
                profile.updatedAt(), false);
    }

    /** 프로필 저장 요청은 인증된 회원의 정보만 교체한다. */
    record Edit(@NotNull @PositiveOrZero Integer conditionVersion, Instant updatedAt,
            @NotNull Preferences preferences, String intro, String scheduleNote, String confirmation) {

        /** 자유 입력을 숨긴다. */
        @Override
        public String toString() {
            return "Edit[가림]";
        }
    }

    /** 화면에서 읽은 버전과 구직 상태다. */
    record Search(@NotNull @PositiveOrZero Integer conditionVersion, @NotNull Instant updatedAt,
            @NotNull InstructorProfile.Status searchStatus) {}

    /** 학원명과 시군구를 필수로 받는다. */
    record Exclude(String academyName, String regionId, String phone) {

        /** 이름과 번호를 숨긴다. */
        @Override
        public String toString() {
            return "Exclude[가림]";
        }
    }

    /** 본인용 프로필 응답이다. 제외 목록과 회원 식별자는 포함하지 않는다. */
    record ProfileView(Preferences preferences, String intro, String scheduleNote, InstructorProfile.Status searchStatus,
            int conditionVersion, Instant conditionChangedAt, Instant completedAt, Instant updatedAt,
            boolean careerVerified) {

        /** 화면의 사용자 입력을 로그로 내보내지 않는다. */
        @Override
        public String toString() {
            return "ProfileView[가림]";
        }
    }

    /** 구직 여부를 바꾸지 않고 본인의 새 조건이 미치는 영향을 조회한다. */
    @PostMapping("/profile/preview")
    ProfileService.Preview preview(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Edit input) {
        return service.preview(user, input.conditionVersion(), input.updatedAt(), input.preferences(),
                input.intro(), input.scheduleNote());
    }
}
