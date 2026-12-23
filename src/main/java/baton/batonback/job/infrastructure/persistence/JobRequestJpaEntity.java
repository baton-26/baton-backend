package baton.batonback.job.infrastructure.persistence;

import baton.batonback.job.domain.JobStatus;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 구인 공고 본문과 이 공고의 버전을 공유하는 세 종류의 하위 조건이다. */
@Entity
@Table(name = "job_request")
public class JobRequestJpaEntity {

    @Id
    UUID id;

    @Column(name = "academy_id", updatable = false)
    UUID academyId;

    @Generated
    @Column(name = "public_no", insertable = false, updatable = false)
    Integer publicNo;

    @Enumerated(EnumType.STRING)
    JobStatus status;
    String title;
    Integer headcount;
    Instant closesAt;
    boolean boardVisible;
    String dutyNote;
    String extraNote;
    String workRegionId;
    String workType;
    String otherSubjectName;
    String payUnit;
    Long payMin;
    Long payMax;
    String termType;
    LocalDate startOn;
    boolean startNegotiable;
    LocalDate endOn;
    Integer minCareerMonths;

    @Column(name = "extra_duties", columnDefinition = "text[]")
    String[] extraDuties;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "adjustments", columnDefinition = "jsonb")
    String adjustments;

    int conditionVersion;
    Instant conditionChangedAt;

    @Version
    @Column(name = "row_version")
    long rowVersion;

    @Column(name = "created_at", updatable = false)
    Instant createdAt;
    Instant updatedAt;

    @ElementCollection
    @CollectionTable(name = "job_subject", joinColumns = @JoinColumn(name = "job_request_id"))
    @Column(name = "subject_code", nullable = false)
    Set<String> subjects = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "job_grade", joinColumns = @JoinColumn(name = "job_request_id"))
    @Column(name = "grade_code", nullable = false)
    Set<String> grades = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "job_slot", joinColumns = @JoinColumn(name = "job_request_id"))
    Set<Slot> slots = new HashSet<>();

    /** 시간표는 요일과 두 시각으로 비교한다. 줄 식별자는 DB가 발급한다. */
    @Embeddable
    record Slot(@Column(nullable = false) short weekday, @Column(name = "start_min", nullable = false) short startMin,
            @Column(name = "end_min", nullable = false) short endMin) {}

    /** 생성은 JPA와 같은 패키지의 매퍼에서 담당한다. */
    protected JobRequestJpaEntity() {}
}
