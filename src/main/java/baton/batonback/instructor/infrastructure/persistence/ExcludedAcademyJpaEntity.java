package baton.batonback.instructor.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 강사에게만 보이는 원문과 추천 대조용 비교 키를 저장한다. */
@Entity
@Table(name = "instructor_excluded_academy")
public class ExcludedAcademyJpaEntity {

    @Id
    @Column(name = "id")
    UUID id;

    @Column(name = "instructor_id")
    UUID instructorId;

    @Column(name = "academy_name")
    String academyName;

    @Column(name = "region_id")
    String regionId;

    @Column(name = "phone")
    String phone;

    @Column(name = "name_key")
    String nameKey;

    @Column(name = "phone_key")
    String phoneKey;

    @Column(name = "created_at")
    Instant createdAt;

    /** JPA와 같은 패키지의 매퍼만 생성한다. */
    protected ExcludedAcademyJpaEntity() {}
}
