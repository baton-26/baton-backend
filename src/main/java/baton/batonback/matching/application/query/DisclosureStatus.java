package baton.batonback.matching.application.query;

import java.time.Instant;

/** 원문 없는 상태 조회 전용 응답이다. 미리보기와 동의 제출 결과는 기존 두 필드를 유지한다. */
public record DisclosureStatus(boolean myConsent, boolean bothConsented, boolean canViewCounterpart,
        Instant viewableUntil, String disclosureVersion, String venueRevision) {}
