package baton.batonback.matching.application.command;

import java.util.UUID;

/** 응답 중이던 추천이 닫힌 공고를 커밋 후 다시 확인한다. */
public record Vacancy(UUID jobId) {}
