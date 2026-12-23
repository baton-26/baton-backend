package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.matchcase.Disclosure.Consent;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 공개 대상의 원문을 복사하지 않고 동의 시점의 근거를 보존한다. */
@Entity
@Table(name = "disclosure_consent")
class DisclosureJpaEntity {

    @Id UUID id;
    UUID caseId;
    @Enumerated(EnumType.STRING)
    Side side;
    UUID slotId;
    @Column(columnDefinition = "text[]")
    String[] fields;
    String noticeVersion;
    int accountInfoVersion;
    Integer academyInfoVersion;
    Instant agreedAt;
    Instant endedAt;
    String endReason;

    /** JPA가 기존 동의를 읽을 때 사용한다. */
    protected DisclosureJpaEntity() {}

    /** 서버가 확인한 정보만 새 동의 행에 기록한다. */
    DisclosureJpaEntity(Consent consent) {
        id = consent.id();
        caseId = consent.caseId();
        side = consent.side();
        slotId = consent.slotId();
        fields = consent.fields().toArray(String[]::new);
        noticeVersion = consent.noticeVersion();
        accountInfoVersion = consent.accountInfoVersion();
        academyInfoVersion = consent.academyInfoVersion();
        agreedAt = consent.agreedAt();
    }

    /** 현재 동의를 읽기 전용 값으로 변환한다. */
    Consent read() {
        return new Consent(id, caseId, side, slotId, List.of(fields), noticeVersion,
                accountInfoVersion, academyInfoVersion, agreedAt);
    }
}
