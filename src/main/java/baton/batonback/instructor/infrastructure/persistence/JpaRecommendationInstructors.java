package baton.batonback.instructor.infrastructure.persistence;

import baton.batonback.instructor.api.RecommendationInstructors;
import baton.batonback.instructor.domain.SubjectGrade;
import baton.batonback.instructor.domain.WeeklySlot;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 후보별로 조건 표를 다시 읽지 않도록 한 페이지의 과목, 지역, 시간을 각각 한 번에 읽는다. */
@Repository
@RequiredArgsConstructor
class JpaRecommendationInstructors implements RecommendationInstructors {

    private final EntityManager em;
    private final InstructorMapper mapper;

    /** 과목과 학년을 같은 행에서 검사한다. 협의 가능한 부분 일치는 후보로 남긴다. */
    @Override
    public List<UUID> searching(List<String> subjects, List<String> grades, UUID cursor, int limit) {
        var after = cursor == null ? "" : " and p.account_id > :cursor";
        var query = em.createNativeQuery("""
                select p.account_id from instructor_profile p
                where p.search_status = 'SEARCHING' and exists (
                    select 1 from instructor_subject_grade t where t.instructor_id = p.account_id
                    and t.subject_code in (:subjects) and t.grade_code in (:grades))
                """ + after + " order by p.account_id", UUID.class)
                .setParameter("subjects", subjects).setParameter("grades", grades).setMaxResults(limit);
        if (cursor != null) query.setParameter("cursor", cursor);
        List<?> rows = query.getResultList();
        return rows.stream().map(UUID.class::cast).toList();
    }

    /** 필수 항목과 구직 가능 기간을 구직 시작 때와 동일하게 검사한다. */
    @Override
    public List<Profile> profiles(Collection<UUID> ids, LocalDate today) {
        if (ids.isEmpty()) return List.of();
        var rows = em.createQuery("""
                select p from InstructorJpaEntity p where p.accountId in :ids and p.searchStatus = SEARCHING
                """, InstructorJpaEntity.class).setParameter("ids", ids).getResultList();
        var teaching = group("select instructor_id, subject_code, grade_code from instructor_subject_grade",
                ids, r -> new SubjectGrade((String) r[1], (String) r[2]));
        var regions = group("select instructor_id, region_id from instructor_region", ids, r -> (String) r[1]);
        var slots = group("select instructor_id, weekday, start_min, end_min from instructor_slot", ids,
                r -> new WeeklySlot(((Number) r[1]).intValue(), ((Number) r[2]).intValue(), ((Number) r[3]).intValue()));
        List<Profile> result = new ArrayList<>();
        for (var row : rows) {
            UUID id = row.accountId;
            var p = mapper.read(row, teaching.getOrDefault(id, List.of()), regions.getOrDefault(id, List.of()),
                    slots.getOrDefault(id, List.of())).preferences();
            if (!p.complete(today)) continue;
            Map<String, Long> pay = new HashMap<>();
            if (p.minHourlyPay() != null) pay.put("HOURLY", p.minHourlyPay());
            if (p.minMonthlyPay() != null) pay.put("MONTHLY", p.minMonthlyPay());
            if (p.minLessonPay() != null) pay.put("PER_LESSON", p.minLessonPay());
            result.add(new Profile(id, row.conditionVersion, row.conditionChangedAt,
                    p.teaching().stream().map(t -> new Teaching(t.subjectCode(), t.gradeCode())).toList(),
                    p.regions(), p.slots().stream().map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList(),
                    p.workTypes(), p.termType(), p.availableFrom(), p.startNegotiable(), p.availableUntil(),
                    Map.copyOf(pay), p.careerMonths(), p.extraDuties(), p.adjustments()));
        }
        return List.copyOf(result);
    }

    /** 고정된 조회문에 후보 번호를 바인딩하고 첫 열인 강사 번호로 묶는다. */
    private <T> Map<UUID, List<T>> group(String select, Collection<UUID> ids, Function<Object[], T> convert) {
        List<?> rows = em.createNativeQuery(select + " where instructor_id in (:ids)", Object[].class)
                .setParameter("ids", ids).getResultList();
        Map<UUID, List<T>> grouped = new HashMap<>();
        for (Object value : rows) {
            Object[] row = (Object[]) value;
            grouped.computeIfAbsent((UUID) row[0], key -> new ArrayList<>()).add(convert.apply(row));
        }
        return grouped;
    }

    /** 학원 모듈의 비교 함수에만 값을 전달한다. */
    @Override
    public Set<UUID> excluded(Collection<UUID> ids, BiPredicate<String, String> sameNameAndDistrict,
            Predicate<String> sameContact) {
        if (ids.isEmpty()) return Set.of();
        var rows = em.createQuery("""
                select e.instructorId, e.nameKey, e.regionId, e.phoneKey from ExcludedAcademyJpaEntity e
                where e.instructorId in :ids
                """, Object[].class).setParameter("ids", ids).getResultList();
        Set<UUID> excluded = new HashSet<>();
        for (var row : rows) {
            if (sameNameAndDistrict.test((String) row[1], (String) row[2]) || sameContact.test((String) row[3])) {
                excluded.add((UUID) row[0]);
            }
        }
        return excluded;
    }

    /** 구직·제외 변경과 동일한 행을 가장 먼저 잠근다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lock(UUID instructorId) {
        return em.find(InstructorJpaEntity.class, instructorId, LockModeType.PESSIMISTIC_WRITE) != null;
    }
}
