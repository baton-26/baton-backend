package baton.batonback.instructor.api;

import java.util.UUID;

/** 매칭 모듈이 같은 트랜잭션 안에서 해당 강사와 진행 중인 건을 재검사할 신호다. */
public record AcademyExcluded(UUID instructorId, UUID entryId) {}
