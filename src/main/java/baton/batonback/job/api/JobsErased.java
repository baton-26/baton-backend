package baton.batonback.job.api;

import java.util.List;
import java.util.UUID;

/** 탈퇴로 공고 원문을 지운 뒤 공고 단위 상담 사본 정리에 필요한 번호만 전달한다. */
public record JobsErased(List<UUID> jobs) {}
