package baton.batonback.matching;

import baton.batonback.matching.domain.matchcase.Disclosure.End;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 각 테스트 전용 PostgreSQL에 직전 배포의 동의 이력을 만들고 실제 Flyway 전환 전후를 비교한다. */
@TestPropertySource(properties = "spring.flyway.target=20261231030200")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class DisclosureNoticeMigrationTests extends DisclosureSupport {

    /** 양쪽 모두 최신 안내로도 409를 받던 면접에서 직접 다시 동의해야 연락처가 열린다. */
    @Test
    void bothPartiesMustReviewTheNewNoticeBeforeReadingContacts() throws Exception {
        agreed();
        db.update("update disclosure_consent set notice_version='v1' where case_id=?", id);
        var ownerBefore = preview(owner);
        var teacherBefore = preview(instructor());
        agree(owner.id(), ownerBefore).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        agree(teacher, teacherBefore).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        var evidence = oldEvidence();

        migrate();

        assertThat(active()).isZero();
        assertThat(oldEvidence()).hasSize(2).isEqualTo(evidence);
        assertThat(count("""
                select count(*) from disclosure_consent where case_id=? and notice_version='v1'
                    and ended_at >= agreed_at and end_reason='NOTICE_CHANGED'
                """)).isEqualTo(2);
        // 전환 직전의 v2 화면도 종료 이력 수가 달라졌으므로 새로 확인해야 한다.
        agree(owner.id(), ownerBefore).andExpect(status().isConflict());
        var current = preview(owner);
        assertThat(current.revision()).isEqualTo(ownerBefore.revision() + 1);
        agree(owner.id(), current).andExpect(status().isOk()).andExpect(jsonPath("$.bothConsented").value(false));
        read(owner.id(), "/counterpart").andExpect(status().isNotFound());
        read(teacher, "/counterpart").andExpect(status().isNotFound());

        agree(teacher, preview(instructor())).andExpect(status().isOk())
                .andExpect(jsonPath("$.bothConsented").value(true));
        assertThat(active()).isEqualTo(2);
        assertThat(count("select count(*) from disclosure_consent where case_id=? and notice_version='v2'")).isEqualTo(2);
        read(owner.id(), "/counterpart").andExpect(status().isOk()).andExpect(jsonPath("$.phone").value(PHONE));
        read(teacher, "/counterpart").andExpect(status().isOk())
                .andExpect(jsonPath("$.academyContact").value("054-111-2222"));
    }

    /** 강사만 동의했던 경우 원장의 첫 미리보기와 동의 여부는 전환으로 바뀌지 않는다. */
    @Test
    void onlyThePreviousSignerNeedsANewPreview() throws Exception {
        confirmed();
        disclosure.consent(instructor(), id, preview(instructor()));
        db.update("update disclosure_consent set notice_version='v1' where case_id=?", id);
        var ownerBefore = preview(owner);
        var teacherBefore = preview(instructor());

        migrate();

        assertThat(active()).isZero();
        assertThat(preview(owner)).isEqualTo(ownerBefore);
        agree(teacher, teacherBefore).andExpect(status().isConflict());
        agree(teacher, preview(instructor())).andExpect(status().isOk())
                .andExpect(jsonPath("$.bothConsented").value(false));
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        agree(owner.id(), ownerBefore).andExpect(status().isOk()).andExpect(jsonPath("$.bothConsented").value(true));
    }

    /** 한쪽만 v1이면 다른 쪽의 v2와 이미 종료된 기록을 보존하고 중복 재동의는 한 번만 처리한다. */
    @Test
    void keepsCurrentConsentAndClosedHistoryWhenOnlyOnePartyNeedsToAgree() throws Exception {
        confirmed();
        disclosure.consent(owner, id, preview(owner));
        db.update("update disclosure_consent set notice_version='v1' where case_id=?", id);
        db.update("""
                insert into disclosure_consent (id, case_id, side, slot_id, fields, notice_version,
                    account_info_version, academy_info_version, agreed_at, ended_at, end_reason)
                select gen_random_uuid(), case_id, side, slot_id, fields, notice_version,
                    account_info_version, academy_info_version, agreed_at - interval '1 day', agreed_at, 'INFO_CHANGED'
                from disclosure_consent where case_id=?
                """, id);
        disclosure.consent(instructor(), id, preview(instructor()));
        String untouched = """
                select to_jsonb(c)::text from disclosure_consent c
                where case_id=? and (notice_version='v2' or end_reason='INFO_CHANGED') order by id
                """;
        var before = db.queryForList(untouched, String.class, id);

        migrate();

        assertThat(db.queryForList(untouched, String.class, id)).hasSize(2).isEqualTo(before);
        assertThat(active()).isOne();
        assertThat(db.queryForObject("""
                select count(*) from disclosure_consent where case_id=? and side='OWNER' and end_reason=?
                """, Integer.class, id, End.NOTICE_CHANGED.name())).isOne();
        read(teacher, "/status").andExpect(status().isOk()).andExpect(jsonPath("$.myConsent").value(true))
                .andExpect(jsonPath("$.bothConsented").value(false));
        read(teacher, "/counterpart").andExpect(status().isNotFound());
        var current = preview(owner);
        assertThat(race(() -> disclosure.consent(owner, id, current),
                () -> disclosure.consent(owner, id, current))).containsOnly(true);
        assertThat(active()).isEqualTo(2);
        assertThat(count("select count(*) from audit_event where target_id=? and action='DISCLOSURE_READY'")).isOne();
        assertThat(db.queryForList("select recipient_id from notification where case_id=? and kind='DISCLOSURE_READY'",
                UUID.class, id)).containsExactlyInAnyOrder(owner.id(), teacher);
    }

    /** 종료 시각과 사유를 제외한 동의 당시의 증거를 행 단위로 비교한다. */
    private List<String> oldEvidence() {
        return db.queryForList("""
                select (to_jsonb(c) - 'ended_at' - 'end_reason')::text from disclosure_consent c
                where case_id=? and notice_version='v1' order by id
                """, String.class, id);
    }

    /** 이번 마이그레이션 한 건만 적용하고 재시작 시 다시 처리하지 않는지 확인한다. */
    private void migrate() {
        var flyway = Flyway.configure().dataSource(db.getDataSource()).target("20261231134000").load();
        assertThat(flyway.migrate().migrationsExecuted).isOne();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }
}
