package baton.batonback.instructor.api;

import java.time.LocalDate;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** 추천에 필요한 구직 조건과 학원 제외 검사만 제공한다. */
public interface RecommendationInstructors {

    /** 공고와 실제로 겹치는 과목·대상 조합이 하나라도 있는 강사를 찾는다. */
    List<UUID> searching(List<String> subjects, List<String> grades, UUID cursor, int limit);

    /** 구직을 중지했거나 기간이 지난 강사는 반환하지 않는다. */
    List<Profile> profiles(Collection<UUID> ids, LocalDate today);

    /** 회원이 제외한 학원의 이름과 연락처는 이 모듈 안에서만 대조한다. */
    Set<UUID> excluded(Collection<UUID> ids, BiPredicate<String, String> sameNameAndDistrict,
            Predicate<String> sameContact);

    /** 실제 추천을 저장하는 동안 구직 변경과 학원 제외 요청이 기다리도록 한다. */
    boolean lock(UUID instructorId);

    /** 실제 수업할 수 있는 과목과 대상의 조합이다. */
    record Teaching(String subject, String grade) {}

    /** 매주 수업할 수 있는 한 구간이다. */
    record Slot(int weekday, int startMin, int endMin) {}

    /** 조건 버전과 비교 가능한 구조화된 희망 조건이다. */
    record Profile(UUID id, int version, Instant changedAt, List<Teaching> teaching, List<String> regions,
            List<Slot> slots, List<String> workTypes, String term, LocalDate start, boolean flexibleStart,
            LocalDate end, Map<String, Long> minimumPay, int career, List<String> duties,
            Map<String, String> adjustments) {}

    /** 모집이나 구직을 잠시 중지한 상대도 기존 매칭의 조건 대조에 포함한다. */
    Profile forChange(UUID id);
}
