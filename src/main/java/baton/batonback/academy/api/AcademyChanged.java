package baton.batonback.academy.api;

import java.util.UUID;

/** 후속 매칭 모듈이 같은 트랜잭션에서 공개 동의와 학원 제외 조건을 재확인할 신호다. */
public record AcademyChanged(UUID academyId, boolean needsReverification, boolean disclosureChanged) {}
