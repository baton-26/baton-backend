package baton.batonback.instructor.api;

import java.util.UUID;

/** 구직 시작이 커밋된 후 모집 중인 공고의 후보를 보완한다. */
public record SearchStarted(UUID instructorId) {}
