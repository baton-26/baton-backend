package baton.batonback.instructor.application.command;

import baton.batonback.account.api.InstructorAccounts;
import baton.batonback.instructor.api.RecommendationEligibility;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.InstructorRepository;
import baton.batonback.region.api.Regions;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 자동 추천과 운영자 직접 추천에 동일한 구직·제외 기준을 적용하는 내부 기능이다. */
@Service
@RequiredArgsConstructor
class RecommendationCheck implements RecommendationEligibility {

    private final InstructorRepository repository;
    private final InstructorAccounts accounts;
    private final Regions regions;
    private final Clock clock;

    /** 추천 저장과 같은 트랜잭션이 아니면 잠금이 먼저 풀리므로 단독 호출을 허용하지 않는다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockAndCheck(UUID instructor, int expectedVersion, String nameKey, String regionId,
            String contactKey) {
        InstructorProfile profile = repository.lock(instructor);
        return nameKey != null && !nameKey.isBlank() && regions.district(regionId) != null
                && profile.status() == InstructorProfile.Status.SEARCHING
                && profile.conditionVersion() == expectedVersion
                && profile.preferences().complete(LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul"))))
                && accounts.active(instructor)
                && !excluded(instructor, nameKey, regionId, contactKey);
    }

    /** 강사의 제외 목록 자체는 외부 모듈에 제공하지 않는다. */
    @Override
    @Transactional(readOnly = true)
    public boolean excluded(UUID instructor, String nameKey, String regionId, String contactKey) {
        String district = regions.district(regionId);
        return repository.matches(instructor, nameKey, district, contactKey);
    }
}
