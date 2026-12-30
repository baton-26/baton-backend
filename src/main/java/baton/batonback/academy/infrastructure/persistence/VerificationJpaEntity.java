package baton.batonback.academy.infrastructure.persistence;

import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.VerificationType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 신청 당시 사본과 해당 회차의 체크리스트 및 결정만 저장한다. */
@Entity
@Table(name = "verification_case")
public class VerificationJpaEntity {

    @Id
    @Column(name = "id")
    UUID id;

    @Column(name = "academy_id")
    UUID academyId;

    @Column(name = "kind")
    String kind;

    @Column(name = "root_case_id")
    UUID rootCaseId;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_type", updatable = false)
    VerificationType verificationType;

    @Column(name = "round_no")
    int roundNo;

    @Column(name = "subject_version")
    int subjectVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "submitted_snapshot", columnDefinition = "jsonb")
    String submittedSnapshot;
    Instant erasedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status")
    ReviewStatus status;

    @Column(name = "check_basic_info")
    boolean checkBasicInfo;

    @Column(name = "check_business")
    boolean checkBusiness;

    @Column(name = "check_authority")
    boolean checkAuthority;

    @Column(name = "submitted_at")
    Instant submittedAt;

    @Column(name = "reviewed_by")
    UUID reviewedBy;

    @Column(name = "reviewed_at")
    Instant reviewedAt;

    @Column(name = "reason")
    String reason;

    @Column(name = "internal_note")
    String internalNote;

    @Version
    @Column(name = "row_version")
    long rowVersion;

    /** JPA와 같은 패키지의 매퍼만 생성한다. */
    protected VerificationJpaEntity() {}
}
