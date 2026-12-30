package baton.batonback.safety.infrastructure.persistence;

import baton.batonback.safety.domain.AbuseReport.Category;
import baton.batonback.safety.domain.AbuseReport.Type;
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

/** 신고자 입력과 서버가 검증한 대상, 신고 당시의 화면 사본을 보관한다. */
@Entity
@Table(name = "abuse_report")
class ReportJpaEntity {

    @Id UUID id;
    UUID reporterId;
    UUID requestId;
    String reportNo;
    @Enumerated(EnumType.STRING) Category category;
    @Enumerated(EnumType.STRING) Type reportType;
    UUID targetAccountId;
    UUID targetJobId;
    UUID targetCaseId;
    UUID targetRoundId;
    String status;
    UUID handledBy;
    String actionLevel;
    String resolution;
    String reporterReply;
    String internalNote;
    Instant resolvedAt;
    Instant erasedAt;
    String reason;
    @JdbcTypeCode(SqlTypes.JSON) String reportedSnapshot;
    @Version long rowVersion;
    Instant createdAt;
}
