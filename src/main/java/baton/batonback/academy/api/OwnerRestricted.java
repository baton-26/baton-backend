package baton.batonback.academy.api;

import java.util.List;
import java.util.UUID;

/** 이용 제한을 받은 원장이 소유한 학원 ID만 구인 모듈에 전달한다. */
public record OwnerRestricted(List<UUID> academies, UUID actor, boolean close) {}
