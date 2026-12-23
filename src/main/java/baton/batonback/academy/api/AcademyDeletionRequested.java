package baton.batonback.academy.api;

import java.util.UUID;

/** 학원을 지우기 전에 구인 모듈이 같은 트랜잭션에서 공고 존재 여부를 검사한다. */
public record AcademyDeletionRequested(UUID academyId) {}
