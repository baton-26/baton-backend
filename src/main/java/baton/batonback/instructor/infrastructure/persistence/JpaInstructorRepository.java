package baton.batonback.instructor.infrastructure.persistence;

import baton.batonback.instructor.domain.ExcludedAcademy;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.InstructorRepository;
import baton.batonback.instructor.domain.SubjectGrade;
import baton.batonback.instructor.domain.WeeklySlot;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 프로필의 행 잠금 이후에만 하위 조건을 바꾼다. */
@Repository
@RequiredArgsConstructor
class JpaInstructorRepository implements InstructorRepository {

    private final EntityManager em;
    private final InstructorMapper mapper;

    /** {@inheritDoc} */
    @Override
    public InstructorProfile find(UUID id) {
        var row = em.find(InstructorJpaEntity.class, id);
        return row == null ? InstructorProfile.draft(id) : read(row);
    }

    /** 같은 회원의 동시 최초 저장도 유일 키 충돌로 요청 전체가 중단되지 않도록 한다. */
    @Override
    public InstructorProfile lockOrCreate(UUID id, Instant now) {
        int inserted = em.createNativeQuery("""
                insert into instructor_profile (account_id, updated_at) values (:id, :now)
                on conflict (account_id) do nothing
                """).setParameter("id", id).setParameter("now", now).executeUpdate();
        return inserted == 1 ? InstructorProfile.draft(id) : lock(id);
    }

    /** {@inheritDoc} */
    @Override
    public InstructorProfile lock(UUID id) {
        return lockExisting(id).orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
    }

    /** 프로필 생성 없이 기존 행만 잠근다. */
    @Override
    public Optional<InstructorProfile> lockExisting(UUID id) {
        return Optional.ofNullable(em.find(InstructorJpaEntity.class, id, LockModeType.PESSIMISTIC_WRITE))
                .map(this::read);
    }

    /** JPA의 비정형 네이티브 결과를 명시한 투영 타입으로 확인한다. */
    private <T> List<T> rows(String sql, Class<T> type, UUID id) {
        List<?> values = em.createNativeQuery(sql, type).setParameter("id", id).getResultList();
        return values.stream().map(type::cast).toList();
    }

    /** 세 컬렉션을 한 번에 조인해 행 수가 곱해지지 않도록 분리해 읽는다. */
    private InstructorProfile read(InstructorJpaEntity row) {
        List<SubjectGrade> teaching = rows("""
                select subject_code, grade_code from instructor_subject_grade where instructor_id = :id
                """, SubjectGrade.class, row.accountId);
        List<String> regions = rows("""
                select region_id from instructor_region where instructor_id = :id
                """, String.class, row.accountId);
        List<WeeklySlot> slots = rows("""
                select cast(weekday as integer), cast(start_min as integer), cast(end_min as integer)
                from instructor_slot where instructor_id = :id
                """, WeeklySlot.class, row.accountId);
        return mapper.read(row, teaching, regions, slots);
    }

    /** 메모나 구직 상태만 바뀌었을 때는 기존 시간표와 조건 행을 그대로 둔다. */
    @Override
    public void save(InstructorProfile before, InstructorProfile after) {
        UUID id = after.accountId();
        mapper.write(em.find(InstructorJpaEntity.class, id), after);
        var old = before.preferences();
        var next = after.preferences();
        if (!old.teaching().equals(next.teaching())) {
            replaceSubjects(id, next.teaching());
        }
        if (!old.regions().equals(next.regions())) {
            replaceRegions(id, next.regions());
        }
        if (!old.slots().equals(next.slots())) {
            replaceSlots(id, next.slots());
        }
        em.flush();
    }

    /** 과목마다 각기 다른 담당 대상을 한 쌍씩 저장한다. */
    private void replaceSubjects(UUID id, List<SubjectGrade> subjects) {
        em.createNativeQuery("delete from instructor_subject_grade where instructor_id = :id")
                .setParameter("id", id).executeUpdate();
        for (var pair : subjects) {
            em.createNativeQuery("""
                    insert into instructor_subject_grade (instructor_id, subject_code, grade_code)
                    values (:id, :subject, :grade)
                    """).setParameter("id", id).setParameter("subject", pair.subjectCode())
                    .setParameter("grade", pair.gradeCode()).executeUpdate();
        }
    }

    /** 사전에 지역 모듈에서 확인한 코드만 받는다. */
    private void replaceRegions(UUID id, List<String> regions) {
        em.createNativeQuery("delete from instructor_region where instructor_id = :id")
                .setParameter("id", id).executeUpdate();
        for (String region : regions) {
            em.createNativeQuery("insert into instructor_region (instructor_id, region_id) values (:id, :region)")
                    .setParameter("id", id).setParameter("region", region).executeUpdate();
        }
    }

    /** 한 트랜잭션 안에서 기존 구간을 지우고 새 구간의 중복을 다시 검사한다. */
    private void replaceSlots(UUID id, List<WeeklySlot> slots) {
        em.createNativeQuery("delete from instructor_slot where instructor_id = :id")
                .setParameter("id", id).executeUpdate();
        for (var slot : slots) {
            em.createNativeQuery("""
                    insert into instructor_slot (id, instructor_id, weekday, start_min, end_min)
                    values (:key, :id, :day, :start, :end)
                    """).setParameter("key", UUID.randomUUID()).setParameter("id", id)
                    .setParameter("day", slot.weekday()).setParameter("start", slot.startMin())
                    .setParameter("end", slot.endMin()).executeUpdate();
        }
    }

    /** {@inheritDoc} */
    @Override
    public Slice<ExcludedAcademy> excluded(UUID id, UUID cursor, int size) {
        var query = em.createQuery("""
                select e.id, e.academyName, e.regionId, e.phone, e.createdAt from ExcludedAcademyJpaEntity e
                where e.instructorId = :id
                """ + (cursor == null ? "" : " and e.id > :cursor") + " order by e.id", ExcludedAcademy.class)
                .setParameter("id", id);
        if (cursor != null) {
            query.setParameter("cursor", cursor);
        }
        return Slice.from(query.setMaxResults(Slice.limit(size)).getResultList(), size, ExcludedAcademy::id);
    }

    /** 학원의 가입 여부는 확인하지 않는다. 중복 기준은 강사 본인의 입력뿐이다. */
    @Override
    public void exclude(UUID id, ExcludedAcademy exclusion) {
        var row = mapper.exclusion(id, exclusion);
        if (matches(id, row.nameKey, row.regionId, null)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        em.persist(row);
        em.flush();
    }

    /** {@inheritDoc} */
    @Override
    public void removeExclusion(UUID id, UUID entry) {
        int removed = em.createQuery("""
                delete from ExcludedAcademyJpaEntity e where e.instructorId = :id and e.id = :entry
                """).setParameter("id", id).setParameter("entry", entry).executeUpdate();
        if (removed == 0) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    /** 전화번호가 없으면 이름과 지역 조합만 일치할 수 있다. */
    @Override
    public boolean matches(UUID id, String nameKey, String district, String contactKey) {
        return em.createQuery("""
                select count(e) from ExcludedAcademyJpaEntity e where e.instructorId = :id
                and ((e.nameKey = :name and e.regionId = :district) or e.phoneKey = :phone)
                """, Long.class).setParameter("id", id).setParameter("name", nameKey)
                .setParameter("district", district).setParameter("phone", contactKey).getSingleResult() > 0;
    }
}
