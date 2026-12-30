package baton.batonback.account.api;

import java.time.Instant;
import java.util.UUID;

/** 매칭 등 기존 종료 처리가 끝난 뒤, 각 모듈이 보유한 개인정보만 같은 트랜잭션에서 파기한다. */
public record MemberErasure(UUID member, boolean owner, Instant at) {}
