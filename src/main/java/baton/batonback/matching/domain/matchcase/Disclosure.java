package baton.batonback.matching.domain.matchcase;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** 잠근 매칭의 현재 확정 일정과 각 당사자가 확인한 정보 버전을 대조한다. */
public record Disclosure(UUID caseId, int scheduleVersion, UUID slotId, int ownerVersion, int instructorVersion,
        int academyVersion, List<Consent> active) {

    private static final String NOTICE = "v2";

    /** 동의한 쪽과 그때 보여 준 항목은 서버가 정한다. */
    public enum Side {
        OWNER(List.of("ACADEMY_NAME", "ACADEMY_CONTACT", "VENUE")),
        INSTRUCTOR(List.of("NAME", "PHONE"));

        private final List<String> fields;

        /** 선택할 수 없는 공개 묶음이다. */
        Side(List<String> fields) {
            this.fields = fields;
        }

        /** 상대의 공개 항목은 종류만 안내한다. */
        public List<String> counterpartFields() {
            return this == OWNER ? INSTRUCTOR.fields : OWNER.fields;
        }
    }

    /** 대상 정보가 바뀌면 해당 측만, 일정이나 자격이 바뀌면 양쪽 모두 종료한다. */
    public enum End {
        ACCOUNT_WITHDRAWN, SUSPENDED, BLOCKED, MATCH_CLOSED, HIRING_DISPUTED, ACADEMY_EXCLUDED,
        SCHEDULE_CHANGED, INFO_CHANGED, REVERIFICATION,
        /** 안내문 변경 시 이전 버전의 동의만 종료하고 새 안내에 대한 동의는 직접 받는다. */
        NOTICE_CHANGED
    }

    /** 저장할 동의 정보다. 장소 자체와 연락처 원문은 포함하지 않는다. */
    public record Consent(UUID id, UUID caseId, Side side, UUID slotId, List<String> fields,
            String noticeVersion, int accountInfoVersion, Integer academyInfoVersion, Instant agreedAt) {}

    /** 미리보기부터 제출 사이에 변경된 장소와 이미 종료한 동의의 재전송까지 검출한다. */
    public record Preview(int scheduleVersion, UUID slotId, List<String> fields, String noticeVersion,
            int accountInfoVersion, Integer academyInfoVersion, Long venueVersion, long revision) {}

    /** 상대의 동의 시각과 정보 원문은 반환하지 않는다. */
    public record Status(boolean myConsent, boolean bothConsented) {}

    /** 주소나 전체 후보 목록 없이 현재 회차의 확정 여부와 장소 입력 여부만 확인한다. */
    public record Schedule(String state, int version, UUID confirmedSlot, Attendance.Status attendance,
            boolean hasVenue) {

        /** 실제로 진행한 면접만 채용 결과 화면에서 다룬다. */
        public boolean held() {
            return "CLOSED".equals(state) && attendance == Attendance.Status.HELD;
        }
    }

    /** 동의와 실제 열람 자격을 구분한다. 거부된 경우 열람 기한이나 비교 값을 내주지 않는다. */
    public record Reading(Status consent, boolean canView, Instant until) {

        /** 기한 경과 또는 결과 확정으로 효력을 잃은 동의를 배치 처리 전에 가린다. */
        static Reading ended() {
            return new Reading(new Status(false, false), false, null);
        }
    }

    /** 공개 값이 있는 원장에게만 해당 학원과 장소의 버전을 제공한다. */
    public Preview preview(Side side, long revision, Long venueVersion) {
        return new Preview(scheduleVersion, slotId, side.fields, NOTICE, version(side),
                side == Side.OWNER ? academyVersion : null, side == Side.OWNER ? venueVersion : null, revision);
    }

    /** 매칭 양쪽의 동의가 같은 일정에 유효한지 매번 다시 계산한다. */
    public Status status(Side side) {
        boolean mine = valid(side);
        return new Status(mine, mine && valid(side == Side.OWNER ? Side.INSTRUCTOR : Side.OWNER));
    }

    /** 확인한 조건이 달라졌으면 새로 확인받는다. 저장된 동일한 동의는 추가하지 않는다. */
    public Optional<Consent> agree(Side side, Preview seen, Preview current, boolean complete, Instant now) {
        if (!complete || !current.equals(seen)) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        if (valid(side)) return Optional.empty();
        if (active.stream().anyMatch(consent -> consent.side() == side)) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        return Optional.of(new Consent(UUID.randomUUID(), caseId, side, slotId, side.fields, NOTICE,
                version(side), current.academyInfoVersion(), now));
    }

    /** 양측 동의가 확인된 경우에만 버전 생성에 사용하는 내부 번호다. */
    public UUID consentId(Side side) {
        return current(side).orElseThrow().id();
    }

    /** 장소만 바뀌어도 제출 전 확인은 다시 받지만 이미 성립한 동의는 유지한다. */
    private boolean valid(Side side) {
        return current(side).isPresent();
    }

    /** 동의 상태와 버전 생성에서 동일한 유효 동의만 선택한다. */
    private Optional<Consent> current(Side side) {
        Integer school = side == Side.OWNER ? academyVersion : null;
        return active.stream().filter(c -> c.side() == side && caseId.equals(c.caseId())
                && slotId.equals(c.slotId()) && c.fields().equals(side.fields) && NOTICE.equals(c.noticeVersion())
                && c.accountInfoVersion() == version(side) && Objects.equals(school, c.academyInfoVersion())).findFirst();
    }

    /** 본인의 버전만 동의 증거로 보관한다. */
    private int version(Side side) {
        return side == Side.OWNER ? ownerVersion : instructorVersion;
    }
}
