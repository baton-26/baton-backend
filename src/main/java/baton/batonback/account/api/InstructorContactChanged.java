package baton.batonback.account.api;

import java.util.UUID;

/** 변경 값 없이 강사의 과거 동의를 종료할 대상만 알린다. */
public record InstructorContactChanged(UUID instructorId) {}
