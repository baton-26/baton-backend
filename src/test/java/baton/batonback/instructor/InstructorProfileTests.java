package baton.batonback.instructor;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.instructor.api.RecommendationEligibility;
import baton.batonback.instructor.application.command.ProfileService;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.Preferences;
import baton.batonback.instructor.domain.SubjectGrade;
import baton.batonback.instructor.domain.WeeklySlot;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.AcademyKeys;
import baton.batonback.shared.BusinessException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 프로필 상태, 시간표 제약과 익명 학원 제외를 실제 DB와 인증 경로에서 확인한다. */
class InstructorProfileTests extends AuthenticatedApiSupport {

    private static final String ME = "/api/v1/instructors/me";
    private static final String CITY = "4719000000";
    private static final String TOWN = "4719010100";

    @Autowired private ProfileService profiles;
    @Autowired private RecommendationEligibility eligibility;
    @Autowired private TransactionTemplate tx;

    /** 과목과 대상이 섞이지 않고 정렬 차이와 설명 변경은 조건 변경으로 세지 않는다. */
    @Test
    void versionTracksMatchingInputsOnly() {
        var user = instructor();
        var first = profiles.save(user, 0, null, preferences(25000L), "수업 소개", null);
        var read = profiles.get(user);
        assertThat(read).isEqualTo(first);
        assertThat(read.preferences().teaching()).containsExactlyInAnyOrder(
                new SubjectGrade("MATH", "H2"), new SubjectGrade("ENGLISH", "M1"));
        var description = profiles.save(user, 1, read.updatedAt(), preferences(25000L), "새 소개", "시간 협의");
        assertThat(description.conditionVersion()).isOne();
        assertThat(description.conditionChangedAt()).isEqualTo(read.conditionChangedAt());
        assertThatThrownBy(() -> profiles.save(user, 1, read.updatedAt(), preferences(27000L), null, null))
                .isInstanceOf(BusinessException.class);
        var pay = profiles.save(user, 1, description.updatedAt(), preferences(26000L), null, null);
        assertThat(pay.conditionVersion()).isEqualTo(2);
        assertThat(profiles.get(user).preferences().minHourlyPay()).isEqualTo(26000L);
    }

    /** 구직 중인 프로필은 필수 조건을 지울 수 없고 중지하면 추천 대상에서 빠진다. */
    @Test
    void requiresCompleteProfileForSearch() {
        var user = instructor();
        var draft = profiles.save(user, 0, null, Preferences.blank(), null, null);
        assertThatThrownBy(() -> profiles.search(user, 1, draft.updatedAt(), InstructorProfile.Status.SEARCHING))
                .isInstanceOf(BusinessException.class);
        var filled = profiles.save(user, 1, draft.updatedAt(), preferences(30000L), null, null);
        var active = profiles.search(user, 2, filled.updatedAt(), InstructorProfile.Status.SEARCHING);
        assertThat(eligible(user, 2)).isTrue();
        assertThat(eligible(user, 1)).isFalse();
        assertThatThrownBy(() -> profiles.save(user, 2, active.updatedAt(), Preferences.blank(), null, null))
                .isInstanceOf(BusinessException.class);
        profiles.search(user, 2, active.updatedAt(), InstructorProfile.Status.PAUSED);
        assertThat(eligible(user, 2)).isFalse();
    }

    /** 강사가 등록한 원문은 본인만 조회하고 비교에는 이름과 시군구 또는 전화번호를 사용한다. */
    @Test
    void districtOrPhoneExclusionIsPrivate() throws Exception {
        var user = instructor();
        var other = instructor();
        var profile = profiles.save(user, 0, null, preferences(26000L), null, null);
        profiles.search(user, 1, profile.updatedAt(), InstructorProfile.Status.SEARCHING);
        String path = ME + "/excluded-academies";
        mvc.perform(post(path).header("Authorization", bearer(user.id())).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"academyName":"테 스트-학원","regionId":"4719000000","phone":"054-000-0000"}
                                """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.academyId").doesNotExist())
                .andExpect(jsonPath("$.matched").doesNotExist());
        assertThat(eligible(user, 1)).isFalse();
        assertThat(eligibility.excluded(user.id(), "다른이름", TOWN, "0540000000")).isTrue();
        assertThat(eligibility.excluded(user.id(), "테스트", "0000000000", null)).isFalse();
        assertThat(profiles.excluded(other, null, 10).items()).isEmpty();
        assertThatThrownBy(() -> profiles.exclude(user, "테스트교습소", CITY, null))
                .isInstanceOf(BusinessException.class);
        var entry = profiles.excluded(user, null, 10).items().getFirst();
        assertThatThrownBy(() -> profiles.remove(other, entry.id())).isInstanceOf(BusinessException.class);
        profiles.remove(user, entry.id());
        assertThat(eligible(user, 1)).isTrue();
    }

    /** 읍면동을 제외 지역으로 쓰거나 중복 시간대를 입력하면 DB 저장 전에 거절한다. */
    @Test
    void rejectsInvalidRegionAndOverlaps() {
        var user = instructor();
        assertThatThrownBy(() -> profiles.exclude(user, "테스트", TOWN, null)).isInstanceOf(BusinessException.class);
        var invalid = new Preferences(null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, List.of(new WeeklySlot(1, 100, 190), new WeeklySlot(1, 150, 200)));
        assertThatThrownBy(() -> profiles.save(user, 0, null, invalid, null, null)).isInstanceOf(BusinessException.class);
        assertThat(profiles.get(user).conditionVersion()).isZero();
        profiles.save(user, 0, null, preferences(25000L), null, null);
        assertThatThrownBy(() -> db.update("""
                insert into instructor_slot (id, instructor_id, weekday, start_min, end_min)
                values (?, ?, 1, 950, 1010)
                """, UUID.randomUUID(), user.id())).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 역할을 검사하고 연락처와 학원명은 어느 자유 입력에서도 허용하지 않는다. */
    @Test
    void verifiesPrivacyAndRole() throws Exception {
        String path = ME + "/profile";
        String token = bearer(member("INSTRUCTOR"));
        mvc.perform(get(path).header("Authorization", bearer(member("OWNER")))).andExpect(status().isForbidden());
        for (String value : List.of("０１０ １２３４ ００００", "바톤 학원", "test@example.invalid", "https://example.invalid")) {
            mvc.perform(put(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"conditionVersion":0,"preferences":{},"intro":"%s"}
                                    """.formatted(value)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("intro"));
        }
        mvc.perform(put(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"conditionVersion":0,"preferences":{"careerMonths":0},"intro":"성인 미술"}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.careerVerified").value(false))
                .andExpect(jsonPath("$.conditionVersion").value(1))
                .andExpect(jsonPath("$.accountId").doesNotExist());
    }

    /** 동시에 두 번 최초 저장하더라도 덮어쓰기나 중복 행이 없어야 한다. */
    @Test
    void concurrentInitialWrites() throws Exception {
        var user = instructor();
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> write = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                profiles.save(user, 0, null, preferences(24000L), null, null);
                return true;
            } catch (BusinessException stale) {
                assertThat(stale.errorCode().status()).isEqualTo(409);
                return false;
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(write);
            var second = pool.submit(write);
            assertThat(first.get()).isNotEqualTo(second.get());
        }
        assertThat(profiles.get(user).conditionVersion()).isOne();
    }

    /** 최초 제외 등록 뒤 서버가 만든 빈 프로필도 조회·수정할 수 있다. */
    @Test
    void excludesBeforeProfileIsWritten() {
        var user = instructor();
        profiles.exclude(user, "바톤 미술", CITY, null);
        var saved = profiles.get(user);
        assertThat(saved.status()).isEqualTo(InstructorProfile.Status.PAUSED);
        assertThat(saved.preferences()).isEqualTo(Preferences.blank());
        profiles.save(user, saved.conditionVersion(), saved.updatedAt(), preferences(23000L), null, null);
        assertThat(profiles.excluded(user, null, 10).items()).hasSize(1);
    }

    /** 시간·지역 변경을 저장하고 외부에서 입력 순서를 바꿔도 버전은 유지한다. */
    @Test
    void changesImportantConditionsButIgnoresOrdering() {
        var user = instructor();
        var old = profiles.save(user, 0, null, preferences(25000L), null, null);
        var value = old.preferences();
        var reordered = new Preferences(value.careerMonths(), value.termType(), value.availableFrom(),
                value.startNegotiable(), null, value.workTypes(), value.minHourlyPay(), null, null,
                value.extraDuties(), null, value.adjustments(), value.teaching().reversed(),
                value.regions().reversed(), value.slots().reversed());
        var same = profiles.save(user, 1, old.updatedAt(), reordered, null, null);
        assertThat(same.conditionVersion()).isOne();
        var replacement = new Preferences(30, "SHORT", null, true, LocalDate.of(2099, 1, 1),
                List.of("PART_TIME"), null, null, 40000L, List.of(), "도예", value.adjustments(),
                List.of(new SubjectGrade("OTHER", "ADULT")), List.of(CITY), List.of(new WeeklySlot(7, 930, 1000)));
        profiles.save(user, 1, same.updatedAt(), replacement, "생활 도예", null);
        var saved = profiles.get(user);
        assertThat(saved.conditionVersion()).isEqualTo(2);
        assertThat(saved.preferences()).isEqualTo(replacement);
    }

    /** 클라이언트가 보낸 코드·급여와 종료일의 조합을 신뢰하지 않는다. */
    @Test
    void rejectsInvalidCodesAndDates() {
        var user = instructor();
        var value = preferences(20000L);
        for (var bad : List.of(
                new Preferences(0, "UNKNOWN", null, false, null, List.of(), null, null, null,
                        null, null, null, null, null, null),
                new Preferences(0, "LONG", null, false, LocalDate.now(), List.of(), null, null, null,
                        null, null, null, null, null, null),
                new Preferences(0, "SHORT", null, true, null, List.of("BAD"), null, null, null,
                        null, null, null, null, null, null),
                new Preferences(0, "SHORT", null, true, null, List.of(), null, null, null,
                        null, null, null, List.of(new SubjectGrade("OTHER", "UNKNOWN")), null, null),
                preferences(0L))) {
            assertThatThrownBy(() -> profiles.save(user, 0, null, bad, null, null))
                    .isInstanceOf(BusinessException.class);
        }
        assertThatThrownBy(() -> profiles.save(user, 0, null, value, null, "카톡 아이디 안내"))
                .isInstanceOf(BusinessException.class);
        assertThat(profiles.get(user).conditionVersion()).isZero();
    }

    /** 강사마다 테스트용 계정을 분리한다. */
    private CurrentUser instructor() {
        return new CurrentUser(member("INSTRUCTOR"), "INSTRUCTOR");
    }

    /** 실제 추천 요청과 같은 트랜잭션에서 같은 학원 조건을 비교한다. */
    private boolean eligible(CurrentUser user, int version) {
        return Boolean.TRUE.equals(tx.execute(status -> eligibility.lockAndCheck(user.id(), version,
                AcademyKeys.name("테스트교습소"), TOWN, null)));
    }

    /** 인접한 수업 시간과 과목별 담당 대상이 서로 다른 예시다. */
    private Preferences preferences(Long wage) {
        return new Preferences(18, "LONG", LocalDate.of(2026, 1, 1), true, null,
                List.of("REGULAR"), wage, null, null, List.of("NONE"), null,
                Map.of("teaching", "REQUIRED", "region", "REQUIRED", "schedule", "NEGOTIABLE",
                        "pay", "REQUIRED", "duties", "NEGOTIABLE"),
                List.of(new SubjectGrade("MATH", "H2"), new SubjectGrade("ENGLISH", "M1")),
                List.of(TOWN, CITY), List.of(new WeeklySlot(1, 900, 990), new WeeklySlot(1, 990, 1020)));
    }
}
