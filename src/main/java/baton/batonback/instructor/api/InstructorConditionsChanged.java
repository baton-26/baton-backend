package baton.batonback.instructor.api;

import java.util.UUID;

/** 변경 전후 버전을 매칭 모듈에 동기 전달한다. 과거 제안은 덮어쓰지 않는다. */
public record InstructorConditionsChanged(UUID instructorId, int fromVersion, int toVersion) {}
