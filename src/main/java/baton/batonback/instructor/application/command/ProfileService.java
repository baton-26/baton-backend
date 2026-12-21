package baton.batonback.instructor.application.command;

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
        UUID id = user.require("INSTRUCTOR");
        var previous = repository.lockOrCreate(id, now());
        previous.expect(version, seenAt);
        var saved = previous.edit(conditions, intro, note, now());
        for (String region : conditions.regions()) {
            if (regions.district(region) == null) {
                throw invalidRegion();
            }
        }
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
        repository.lockOrCreate(id, now());
        repository.exclude(id, entry);
        events.publishEvent(new AcademyExcluded(id, entry.id()));
        return entry;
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
}
