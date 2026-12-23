package baton.batonback.instructor.domain;

import baton.batonback.shared.Slice;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 본인 프로필을 기준으로 자식 조건과 학원 제외의 저장 순서를 보장한다. */
public interface InstructorRepository {

    /** 조회에는 강제로 잠금을 걸지 않는다. */
    InstructorProfile find(UUID id);

    /** 최초 작성도 동시에 한 요청만 성공하도록 프로필을 먼저 준비한다. */
    InstructorProfile lockOrCreate(UUID id, Instant now);

    /** 구직 중지처럼 프로필 작성 전에도 들어올 수 있는 요청에 사용한다. */
    Optional<InstructorProfile> lockExisting(UUID id);

    /** 추천과 구직 상태 변경이 겹치지 않게 현재 프로필을 잠근다. */
    InstructorProfile lock(UUID id);

    /** 프로필과 달라진 과목·지역·가능 시간만 반영한다. */
    void save(InstructorProfile before, InstructorProfile after);

    /** 본인의 제외 목록만 조회한다. */
    Slice<ExcludedAcademy> excluded(UUID id, UUID cursor, int size);

    /** 이름과 시군구가 중복되면 새 행을 만들지 않는다. */
    void exclude(UUID id, ExcludedAcademy exclusion);

    /** 소유자가 일치하는 항목만 삭제한다. */
    void removeExclusion(UUID id, UUID entry);

    /** 학원 이름과 시군구 조합 또는 전화번호가 일치하는지 검사한다. */
    boolean matches(UUID id, String nameKey, String district, String contactKey);
}
