package baton.batonback.matching;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/** 실제 이전 스키마에 기존 추천·취소·재추천과 처리 중인 신고를 만든 뒤 업그레이드한다. */
class PrivacyMigrationTests {

    /** 과거 회차의 종료 시각, 새 회차, 신고 순번을 각각 독립적으로 검증한다. */
    @Test
    void upgradesExistingRecommendationsAndReports() {
        try (var postgres = new PostgreSQLContainer("postgres:18.7-trixie")) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("20261229102400").load().migrate();
            var db = new JdbcTemplate(source);
            prepare(db);
            Flyway.configure().dataSource(source).target("20261231030200").load().migrate();
            assertThat(db.queryForMap("""
                    select count(distinct table_name) as tables, count(*) as columns
                    from information_schema.columns where table_schema='public' and table_name<>'flyway_schema_history'
                    """)).containsEntry("tables", 30L).containsEntry("columns", 314L);
            assertThat(db.queryForObject("""
                    select count(*) from information_schema.table_constraints
                    where table_schema='public' and constraint_type='FOREIGN KEY'
                    """, Integer.class)).isEqualTo(62);
            assertThat(db.queryForObject("select archived_at from match_round where round_no=1", Instant.class))
                    .isEqualTo(Instant.parse("2026-11-08T00:00:00Z"));
            assertThat(db.queryForObject("select archived_at from match_round where round_no=2", Instant.class))
                    .isNull();
            assertThat(db.queryForObject("select last_number from report_number_counter where report_year=2026",
                    Long.class)).isEqualTo(42);
            assertThat(db.queryForObject("select count(*) from abuse_report where erased_at is null and status='NEW'",
                    Integer.class)).isEqualTo(2);
        }
    }

    /** 응답 종료, 학원 제외 취소, 재추천 시각을 서로 다르게 둔다. */
    private void prepare(JdbcTemplate db) {
        var owner = UUID.randomUUID();
        var teacher = UUID.randomUUID();
        var academy = UUID.randomUUID();
        var job = UUID.randomUUID();
        var id = UUID.randomUUID();
        var original = UUID.randomUUID();
        db.update("""
                insert into account(id,role,status,info_version,created_at,updated_at)
                values (?,'OWNER','ACTIVE',1,now(),now()), (?,'INSTRUCTOR','ACTIVE',1,now(),now())
                """, owner, teacher);
        db.update("insert into instructor_profile(account_id, updated_at) values (?,now())", teacher);
        db.update("""
                insert into academy(id, owner_id, verification_status, created_at, updated_at)
                values (?,?,'APPROVED',now(),now())
                """, academy, owner);
        db.update("""
                insert into job_request(id,academy_id,created_at,updated_at) values (?,?,now(),now())
                """, job, academy);
        db.update("""
                insert into match_case(id,job_request_id,instructor_id,owner_id,match_no,source,state,created_at,updated_at)
                values (?,?,?,?,256001,'SERVER','RESPONDING',now(),now())
                """, id, job, teacher, owner);
        db.update("""
                insert into match_round(id,case_id,round_no,kind,sent_at,expires_at,job_version,instructor_version,
                    snapshot,match_grade,outcome,closed_at)
                values (?,?,1,'RECOMMEND','2026-11-01T00:00:00Z','2026-11-04T00:00:00Z',1,1,'{}','EXACT','MATCHED','2026-11-02T00:00:00Z'),
                    (gen_random_uuid(),?,2,'RECOMMEND','2026-11-12T00:00:00Z','2026-11-15T00:00:00Z',1,2,'{}','EXACT',null,null)
                """, original, id, id);
        db.update("""
                insert into progress_event(id,case_id,event_type,visibility,occurred_at,details)
                values (gen_random_uuid(),?,'EXCLUDED_AUTO_CLOSED','OPERATOR_ONLY','2026-11-08T00:00:00Z','{}')
                """, id);
        for (var no : List.of("2026-0042", "2026-0007")) {
            db.update("""
                    insert into abuse_report(id, reporter_id, request_id, report_no, category, report_type,
                        target_account_id, target_case_id, target_round_id, status, reason, reported_snapshot, created_at)
                    values (gen_random_uuid(),?,gen_random_uuid(),?,'OTHER','NO_SHOW',?,?,?,'NEW','면접 불참','{}',now())
                    """, owner, no, teacher, id, original);
        }
    }
}
