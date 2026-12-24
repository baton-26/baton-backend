package baton.batonback.academy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 배포 직전 스키마에서 실제 PostgreSQL로 이관과 구버전 앱의 추가 제출을 확인한다. */
class VerificationMigrationTests {

    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-trixie");
    private final UUID academy = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID reviewer = UUID.randomUUID();
    private JdbcTemplate db;
    private Flyway upgrade;

    /** 시나리오마다 빈 테스트 컨테이너에 직전 배포분까지 설치한다. */
    @BeforeEach
    void preparePreviousRelease() {
        postgres.start();
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(source).target("20261223225000").load().migrate();
        upgrade = Flyway.configure().dataSource(source).target("20261224005109").load();
        db = new JdbcTemplate(source);
        var owner = UUID.randomUUID();
        db.update("""
                INSERT INTO account(id, role, status, info_version, created_at, updated_at)
                VALUES (?, 'OWNER', 'ACTIVE', 1, now(), now()), (?, 'OPERATOR', 'ACTIVE', 1, now(), now())
                """, owner, reviewer);
        for (var id : new UUID[]{academy, other}) {
            db.update("""
                    INSERT INTO academy(id, owner_id, verification_status, created_at, updated_at)
                    VALUES (?, ?, 'PENDING', now(), now())
                    """, id, owner);
        }
    }

    /** 테스트 전용 DB의 수명은 한 시나리오로 제한한다. */
    @AfterEach
    void stopDatabase() {
        postgres.stop();
    }

    /** 보완이 끝난 회차의 최종 결과로 다음 묶음을 분류하고 기존 열은 그대로 보존한다. */
    @Test
    void classifiesEachAcademyAndPreservesEveryOtherColumn() {
        var first = submit(academy, null, 1, 1, 1, "SUPPLEMENT_REQUESTED");
        submit(academy, first, 2, 2, 2, "APPROVED");
        var recheck = submit(academy, null, 1, 3, 3, "SUPPLEMENT_REQUESTED");
        submit(academy, recheck, 2, 3, 4, "REJECTED");
        var retry = submit(academy, null, 1, 3, 5, "SUPPLEMENT_REQUESTED");
        submit(academy, retry, 2, 3, 6, "APPROVED");
        submit(academy, null, 1, 4, 7, "PENDING");
        submit(other, null, 1, 5, 1, "REJECTED");
        submit(other, null, 1, 5, 2, "PENDING");
        var instructor = instructorCase();
        var before = originalColumns();

        upgrade.migrate();

        assertThat(originalColumns()).isEqualTo(before);
        assertThat(types(academy)).containsExactly("INITIAL", "INITIAL", "REVERIFICATION", "REVERIFICATION",
                "REAPPLICATION", "REAPPLICATION", "REVERIFICATION");
        assertThat(types(other)).containsExactly("INITIAL", "REAPPLICATION");
        assertThat(db.queryForObject("SELECT verification_type FROM verification_case WHERE id = ?",
                String.class, instructor)).isNull();
        assertThatThrownBy(() -> db.update("UPDATE verification_case SET verification_type='INITIAL' WHERE id=?",
                instructor)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("UPDATE verification_case SET verification_type='UNKNOWN' WHERE id=?",
                first)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("UPDATE verification_case SET verification_type=NULL WHERE id=?",
                first)).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 신청 시각만으로 묶음 순서를 알 수 없으면 전체 이관이 취소되어야 한다. */
    @Test
    void ambiguousHistoryStopsMigration() {
        submit(academy, null, 1, 1, 1, "REJECTED");
        submit(academy, null, 1, 2, 1, "PENDING");
        assertMigrationRejected();
    }

    /** 보완 회차를 건너뛴 이력을 새 신청으로 덮지 않는다. */
    @Test
    void brokenSupplementChainStopsMigration() {
        var root = submit(academy, null, 1, 1, 1, "SUPPLEMENT_REQUESTED");
        submit(academy, root, 3, 1, 2, "PENDING");
        assertMigrationRejected();
    }

    /** 구버전으로 복귀해 새 열을 보내지 않아도 세 가지 유형과 보완 이력을 남긴다. */
    @Test
    void legacyInsertsStillWorkAfterUpgrade() {
        upgrade.migrate();
        submit(academy, null, 1, 1, 1, "APPROVED");
        var recheck = submit(academy, null, 1, 2, 2, "SUPPLEMENT_REQUESTED");
        submit(academy, recheck, 2, 3, 3, "REJECTED");
        submit(academy, null, 1, 3, 4, "PENDING");
        assertThat(types(academy)).containsExactly("INITIAL", "REVERIFICATION", "REVERIFICATION", "REAPPLICATION");
        // 구버전 호환 경로도 아직 결정되지 않은 묶음 뒤에 임의로 새 유형을 붙이지 않는다.
        assertThatThrownBy(() -> submit(academy, null, 1, 3, 5, "REJECTED"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 중단 시 새 열과 부분 분류가 남지 않는지 확인한다. */
    private void assertMigrationRejected() {
        var before = originalColumns();
        assertThatThrownBy(() -> upgrade.migrate()).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("Ambiguous academy verification history");
        assertThat(db.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_name='verification_case' AND column_name='verification_type'
                """, Integer.class)).isZero();
        assertThat(originalColumns()).isEqualTo(before);
    }

    /** 구버전의 열만 사용해 제출일과 판정 결과가 정해진 회차를 넣는다. */
    private UUID submit(UUID school, UUID root, int round, int version, int day, String status) {
        UUID id = UUID.randomUUID();
        var submitted = Timestamp.from(Instant.parse("2026-01-01T00:00:00Z").plus(day, ChronoUnit.DAYS));
        boolean pending = status.equals("PENDING");
        db.update("""
                INSERT INTO verification_case(id, academy_id, kind, root_case_id, round_no, subject_version,
                    submitted_snapshot, status, submitted_at, reviewed_by, reviewed_at, reason, internal_note,
                    check_basic_info, check_business, check_authority, row_version)
                VALUES (?, ?, 'ACADEMY', ?, ?, ?, '{"name":"예시"}', ?, ?, ?, ?, ?, ?, true, true, true, ?)
                """, id, school, root == null ? id : root, round, version, status, submitted,
                pending ? null : reviewer, pending ? null : submitted, pending ? null : "처리 결과",
                pending ? null : "내부 기록", pending ? 0 : 1);
        return id;
    }

    /** 학원 검수와 같은 테이블을 사용하는 강사 검수 이력을 만든다. */
    private UUID instructorCase() {
        UUID teacher = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO account(id, role, status, info_version, created_at, updated_at)
                VALUES (?, 'INSTRUCTOR', 'ACTIVE', 1, now(), now())
                """, teacher);
        db.update("INSERT INTO instructor_profile(account_id, updated_at) VALUES (?, now())", teacher);
        db.update("""
                INSERT INTO verification_case(id, instructor_id, kind, root_case_id, round_no,
                    subject_version, submitted_snapshot, status, submitted_at)
                VALUES (?, ?, 'INSTRUCTOR', ?, 1, 1, '{}', 'PENDING', now())
                """, id, teacher, id);
        return id;
    }

    /** 추가한 칸만 제외하고 모든 기존 값을 ID순으로 대조한다. */
    private List<String> originalColumns() {
        return db.queryForList("SELECT (to_jsonb(v) - 'verification_type')::text FROM verification_case v ORDER BY id",
                String.class);
    }

    /** 한 학원의 신청 유형을 오래된 순서로 읽는다. */
    private List<String> types(UUID school) {
        return db.queryForList("SELECT verification_type FROM verification_case WHERE academy_id=? ORDER BY submitted_at",
                String.class, school);
    }
}
