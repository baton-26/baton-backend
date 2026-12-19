package baton.batonback.instructor.infrastructure.persistence;

import baton.batonback.instructor.domain.InstructorProfile.Status;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 강사 프로필 한 행이다. 작성 조건은 서비스에서 프로필을 잠그고 저장한다. */
@Entity
@Table(name = "instructor_profile")
public class InstructorJpaEntity {

    @Id
    @Column(name = "account_id")
    UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "search_status")
    Status searchStatus;

    @Column(name = "career_months")
    Integer careerMonths;

    @Column(name = "term_type")
    String termType;

    @Column(name = "available_from")
    LocalDate availableFrom;

    @Column(name = "start_negotiable")
    boolean startNegotiable;

    @Column(name = "available_until")
    LocalDate availableUntil;

    @Column(name = "work_types", columnDefinition = "text[]")
    String[] workTypes;

    @Column(name = "min_hourly_pay")
    Long minHourlyPay;

    @Column(name = "min_monthly_pay")
    Long minMonthlyPay;

    @Column(name = "min_lesson_pay")
    Long minLessonPay;

    @Column(name = "extra_duties", columnDefinition = "text[]")
    String[] extraDuties;

    @Column(name = "other_subject_name")
    String otherSubjectName;

    @Column(name = "intro")
    String intro;

    @Column(name = "schedule_note")
    String scheduleNote;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "adjustments", columnDefinition = "jsonb")
    String adjustments;

    @Column(name = "condition_version")
    int conditionVersion;

    @Column(name = "condition_changed_at")
    Instant conditionChangedAt;

    @Column(name = "completed_at")
    Instant completedAt;

    @Column(name = "updated_at")
    Instant updatedAt;

    /** JPA와 같은 패키지의 매퍼만 생성한다. */
    protected InstructorJpaEntity() {}
}
