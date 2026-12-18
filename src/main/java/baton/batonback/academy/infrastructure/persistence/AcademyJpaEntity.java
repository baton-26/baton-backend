package baton.batonback.academy.infrastructure.persistence;

import baton.batonback.academy.domain.ReviewStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** 한 학원과 두 버전, 낙관적 잠금 번호를 저장한다. */
@Entity
@Table(name = "academy")
public class AcademyJpaEntity {

    @Id
    @Column(name = "id")
    UUID id;

    @Column(name = "owner_id")
    UUID ownerId;

    @Column(name = "region_id")
    String regionId;

    @Column(name = "alias")
    String alias;

    @Column(name = "name")
    String name;

    @Column(name = "name_key")
    String nameKey;

    @Column(name = "contact")
    String contact;

    @Column(name = "contact_key")
    String contactKey;

    @Column(name = "address")
    String address;

    @Column(name = "business_id")
    String businessId;

    @Column(name = "representative_name")
    String representativeName;

    @Column(name = "opened_on")
    LocalDate openedOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status")
    ReviewStatus verificationStatus;

    @Column(name = "verification_version")
    int verificationVersion;

    @Column(name = "info_version")
    int infoVersion;

    @Version
    @Column(name = "row_version")
    long rowVersion;

    @Column(name = "created_at")
    Instant createdAt;

    @Column(name = "updated_at")
    Instant updatedAt;

    /** JPA와 같은 패키지의 매퍼만 생성한다. */
    protected AcademyJpaEntity() {}
}
