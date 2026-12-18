package baton.batonback.academy.api;

import java.util.UUID;

/** 구인 기능이 연결되면 공고 초안이 남아 있는 학원 삭제를 같은 트랜잭션에서 거절한다. */
public record AcademyDeletionRequested(UUID academyId) {}
