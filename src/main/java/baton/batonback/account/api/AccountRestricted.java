package baton.batonback.account.api;

import java.util.UUID;

/** 정지 즉시 모집과 구직, 매칭을 같은 트랜잭션에서 정리하라는 신호다. */
public record AccountRestricted(UUID member, boolean owner, UUID actor) {}
