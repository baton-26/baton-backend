package baton.batonback.matching.infrastructure.persistence;

import baton.batonback.matching.domain.policy.ConditionMatch.Grade;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 같은 매칭 안에 회차별 응답과 발송 시점의 익명 조건만 보존한다. */
@Entity
@Table(name = "match_round")
public class MatchRoundJpaEntity {

    @Id UUID id;
    UUID caseId;
    int roundNo;
    String kind;
    String changedSide;
    Instant sentAt;
    Instant expiresAt;
    String ownerIntent;
    Instant ownerIntentAt;
    String instructorIntent;
    Instant instructorIntentAt;
    int jobVersion;
    int instructorVersion;
    @JdbcTypeCode(SqlTypes.JSON)
    String snapshot;
    @Enumerated(EnumType.STRING)
    Grade matchGrade;
    String outcome;
    Instant closedAt;
    Instant archivedAt;

    /** 생성은 매퍼와 JPA가 담당한다. */
    protected MatchRoundJpaEntity() {}
}
