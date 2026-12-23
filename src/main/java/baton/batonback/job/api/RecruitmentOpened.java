package baton.batonback.job.api;

import java.util.UUID;

/** 모집 시작·재개가 저장되면 해당 공고의 빈자리를 확인한다. */
public record RecruitmentOpened(UUID jobId) {}
