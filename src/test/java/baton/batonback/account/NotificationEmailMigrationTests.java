package baton.batonback.account;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/** 기존 링크의 인증 대상, 해시와 소비 기록이 새 목적을 추가한 뒤에도 보존되는지 확인한다. */
class NotificationEmailMigrationTests {

    /** 이전 마이그레이션까지 적용한 PostgreSQL에 기존 세 용도의 인증 요청을 둔다. */
    @Test
    void preservesExistingChallenges() {
        try (var postgres = new PostgreSQLContainer("postgres:18.7-trixie")) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword());
            Flyway.configure().dataSource(source).target("20261224005109").load().migrate();
            var db = new JdbcTemplate(source);
            UUID account = UUID.randomUUID();
            UUID identity = UUID.randomUUID();
            db.update("""
                    insert into account(id, role, status, info_version, created_at, updated_at)
                    values (?, 'OWNER', 'ACTIVE', 1, now(), now())
                    """, account);
            db.update("""
                    insert into auth_identity(id, account_id, provider, provider_subject, password_hash, created_at)
                    values (?, ?, 'EMAIL', 'old@example.invalid', 'test-only', now())
                    """, identity, account);
            db.update("""
                    insert into auth_challenge(id, account_id, identity_id, purpose, target, secret_digest,
                        failed_attempts, created_at, expires_at, consumed_at, invalidated_at)
                    select gen_random_uuid(), ?, ?, purpose, 'old@example.invalid', decode('ab', 'hex'), 0,
                        now(), now()+interval '1 hour', case when purpose='EMAIL_VERIFY' then now() end,
                        case when purpose='PHONE_VERIFY' then now() end
                    from unnest(array['EMAIL_VERIFY','PASSWORD_RESET','PHONE_VERIFY']) as purpose
                    """, account, identity);

            String snapshot = "select to_jsonb(c)::text from auth_challenge c order by id";
            var previous = db.queryForList(snapshot, String.class);
            assertThat(previous).hasSize(3);
            var result = Flyway.configure().dataSource(source).target("20261228093000").load().migrate();
            assertThat(result.migrationsExecuted).isOne();
            assertThat(db.queryForList(snapshot, String.class)).isEqualTo(previous);
        }
    }
}
