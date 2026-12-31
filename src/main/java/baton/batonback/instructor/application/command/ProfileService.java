package baton.batonback.instructor.application.command;

import baton.batonback.instructor.api.ProfileConditionChanges;
import baton.batonback.instructor.application.query.TeachingProfile;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import baton.batonback.account.api.InstructorAccounts;
import baton.batonback.instructor.api.AcademyExcluded;
import baton.batonback.instructor.api.InstructorConditionsChanged;
import baton.batonback.instructor.api.SearchStarted;
import baton.batonback.instructor.domain.ExcludedAcademy;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.InstructorRepository;
import baton.batonback.instructor.domain.Preferences;
import baton.batonback.platform.CurrentUser;
import baton.batonback.region.api.Regions;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.FieldViolation;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 본인 프로필, 구직 상태와 제외 목록을 동일한 강사 행을 기준으로 변경한다. */
@Service
@RequiredArgsConstructor
@Transactional
public class ProfileService {

    private final InstructorRepository repository;
    private final ProfileConditionChanges changes;
    private final JsonMapper json;
    private final InstructorAccounts accounts;
    private final Regions regions;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    /** 여러 표를 읽는 동안 다른 저장 결과가 섞이지 않게 한 시점의 스냅샷을 조회한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InstructorProfile get(CurrentUser user) {
        return repository.find(user.require("INSTRUCTOR"));
    }

    /** 입력을 전부 확인한 뒤 조건과 시간표를 함께 저장한다. */
    public InstructorProfile save(CurrentUser user, int version, Instant seenAt, Preferences conditions,
            String intro, String note) {
        return save(user, version, seenAt, conditions, intro, note, null);
    }

    /** 프로필 잠금 이후에 상대 조건과 대상을 다시 확인한다. */
    public InstructorProfile save(CurrentUser user, int version, Instant seenAt, Preferences conditions,
            String intro, String note, String confirmation) {
        UUID id = user.require("INSTRUCTOR");
        requireActive(id);
        var previous = repository.lockOrCreate(id, now());
        previous.expect(version, seenAt);
        var at = now();
        var saved = validate(previous, conditions, intro, note, at);
        changes.apply(revision(previous, saved), confirmation, at);
        repository.save(previous, saved);
        if (previous.conditionVersion() > 0 && saved.conditionVersion() != previous.conditionVersion()) {
            events.publishEvent(new InstructorConditionsChanged(id, previous.conditionVersion(), saved.conditionVersion()));
        }
        return saved;
    }

    /** 시작할 때 회원 상태와 희망 조건을 재확인한다. 중지만으로 기존 추천은 종료하지 않는다. */
    public InstructorProfile search(CurrentUser user, int version, Instant seenAt, InstructorProfile.Status status) {
        UUID id = user.require("INSTRUCTOR");
        var previous = repository.lock(id);
        previous.expect(version, seenAt);
        if (status == InstructorProfile.Status.SEARCHING && !accounts.active(id)) {
            throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        }
        var result = previous.search(status, now());
        if (result != previous) {
            repository.save(previous, result);
            if (status == InstructorProfile.Status.SEARCHING) {
                events.publishEvent(new SearchStarted(id));
            }
        }
        return result;
    }

    /** 프로필 작성 전에도 현재 다니는 학원을 미리 제외할 수 있다. */
    public ExcludedAcademy exclude(CurrentUser user, String name, String district, String phone) {
        UUID id = user.require("INSTRUCTOR");
        var entry = new ExcludedAcademy(UUID.randomUUID(), name, district, phone, now());
        if (!district.equals(regions.district(district))) {
            throw invalidRegion();
        }
        requireActive(id);
        repository.lockOrCreate(id, now());
        repository.exclude(id, entry);
        events.publishEvent(new AcademyExcluded(id, entry.id()));
        return entry;
    }

    /** 요청 인증 뒤 탈퇴가 먼저 커밋됐다면 프로필이나 제외 연락처를 다시 쓰지 않는다. */
    private void requireActive(UUID id) {
        if (!accounts.lockActive(id)) throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
    }

    /** 제외 해제는 이미 종료한 매칭을 복구하지 않는다. */
    public void remove(CurrentUser user, UUID entry) {
        UUID id = user.require("INSTRUCTOR");
        repository.lock(id);
        repository.removeExclusion(id, entry);
    }

    /** 본인이 입력한 내용만 보여 주며 일치 여부는 조회하지 않는다. */
    @Transactional(readOnly = true)
    public Slice<ExcludedAcademy> excluded(CurrentUser user, UUID cursor, int size) {
        return repository.excluded(user.require("INSTRUCTOR"), cursor, size);
    }

    /** 등록되지 않은 지역을 입력한 경우에만 지역 오류를 알린다. */
    private BusinessException invalidRegion() {
        return new BusinessException(CommonErrorCode.REQUEST_INVALID,
                List.of(new FieldViolation("regionId", "REGION", "지원하는 지역을 선택해 주세요.")));
    }

    /** 저장 직후 반환한 시각과 PostgreSQL에서 다시 읽는 값의 정밀도를 맞춘다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** 이전 조건과 수정안, 영향받는 익명 매칭을 본인에게만 돌려준다. */
    public record Preview(int conditionVersion, Instant updatedAt, boolean changed, Preferences before,
            Preferences after, ProfileConditionChanges.Impact impact) {}

    /** 프로필이 없는 경우에도 행을 생성하지 않고 같은 시점의 데이터를 대조한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(CurrentUser user, int version, Instant seenAt, Preferences conditions,
            String intro, String note) {
        var previous = repository.find(user.require("INSTRUCTOR"));
        previous.expect(version, seenAt);
        var at = now();
        var next = validate(previous, conditions, intro, note, at);
        var edit = revision(previous, next);
        return new Preview(version, seenAt, edit.changed(), previous.preferences(), conditions, changes.preview(edit, at));
    }

    /** 프로필 검증과 희망 지역 코드 확인을 저장과 미리보기에 같이 적용한다. */
    private InstructorProfile validate(InstructorProfile previous, Preferences conditions, String intro,
            String note, Instant at) {
        var next = previous.edit(conditions, intro, note, at);
        for (String region : conditions.regions()) {
            if (regions.district(region) == null) throw invalidRegion();
        }
        return next;
    }

    /** 자유 입력을 공개하지 않고 마지막 수정 시각과 요청 내용을 식별한다. */
    private ProfileConditionChanges.Revision revision(InstructorProfile previous, InstructorProfile next) {
        var bytes = json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsBytes(new Object[]{previous.conditionVersion(), previous.updatedAt(),
                        next.preferences(), next.intro(), next.scheduleNote()});
        return new ProfileConditionChanges.Revision(previous.accountId(), UUID.nameUUIDFromBytes(bytes),
                !previous.preferences().equals(next.preferences()), TeachingProfile.from(previous), TeachingProfile.from(next));
    }
}
