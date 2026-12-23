package baton.batonback.matching.application.command;

import java.util.UUID;

/** 매칭 종료 또는 조건 변경으로 새로운 추천이 가능한 공고를 커밋 후 다시 확인한다. */
public record Vacancy(UUID jobId) {}
