package baton.batonback.academy;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.academy.application.command.AcademyReviewService;
import baton.batonback.academy.application.command.AcademyService;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.Verification;
import baton.batonback.academy.domain.VerificationType;
import baton.batonback.notification.api.VerificationNotifications;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 여러 원장과 운영자가 같은 검수 건을 다룰 때의 권한과 저장 경계를 확인한다. */
class AcademyApiTests extends AuthenticatedApiSupport {

    private static final String ACADEMIES = "/api/v1/academies";
    private static final String ADMIN = "/api/v1/admin/academy-verifications";
    private static final String CONTACT = "054-000-0000";

    @Autowired private AcademyService academies;
    @Autowired private AcademyReviewService reviews;
    @Autowired private TransactionTemplate transactions;
    @Autowired private VerificationNotifications notifications;

    /** 소유권과 운영자 권한을 분리하고 원장 응답에 내부 검수 정보를 노출하지 않는다. */
    @Test
    void roleAndPrivacyBoundaries() throws Exception {
        UUID owner = member("OWNER");
        String token = bearer(owner);
        String other = bearer(member("OWNER"));
        String admin = bearer(member("OPERATOR"));
        String path = mvc.perform(post(ACADEMIES).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"테스트학원","alias":"본원","regionId":"4719000000","address":"예시로 1",
                                "contact":"0540000000","businessId":"000-00-00000",
                                "representativeName":"테스트","openedOn":"2020-01-01"}
                                """))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.rowVersion").value(0))
                .andReturn().getResponse().getContentAsString();
        String academy = ACADEMIES + "/" + (String) JsonPath.read(path, "$.id");
        mvc.perform(get(academy).header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(get(ACADEMIES).header("Authorization", bearer(member("INSTRUCTOR"))))
                .andExpect(status().isForbidden());
        var response = mvc.perform(post(academy + "/verifications").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"rowVersion":0,"verificationVersion":1,"verificationType":"REAPPLICATION"}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.verificationType").value("INITIAL"))
                .andReturn().getResponse();
        String review = JsonPath.read(response.getContentAsString(), "$.id");
        mvc.perform(get(ADMIN + "/" + review).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get(academy + "/verifications").header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(get(ADMIN).header("Authorization", admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].snapshot").doesNotExist());
        mvc.perform(get(ADMIN + "/" + review).header("Authorization", admin))
                .andExpect(jsonPath("$.review.snapshot.businessId").value("0000000000"));
        mvc.perform(post(ADMIN + "/" + review + "/decide").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"rowVersion":0,"academyVersion":1,"decision":{"status":"SUPPLEMENT_REQUESTED",
                                "checkBasicInfo":true,"checkBusiness":false,"checkAuthority":false,
                                "reason":"다시 확인","internalNote":"비공개 메모"}}
                                """))
                .andExpect(status().isNoContent());
        mvc.perform(get(academy + "/verifications").header("Authorization", token))
                .andExpect(jsonPath("$.items[0].verificationType").value("INITIAL"))
                .andExpect(jsonPath("$.items[0].reason").value("다시 확인"))
                .andExpect(jsonPath("$.items[0].internalNote").doesNotExist());
        assertThat(db.queryForObject("select count(*) from audit_event where target_id=?", Integer.class,
                UUID.fromString(review))).isEqualTo(2);
    }

    /** 회차별 사본, 보완 뒤 새 회차, 연락처 변경과 재검수 차이를 확인한다. */
    @Test
    void resubmissionPreservesSnapshotAndContactDoesNotTriggerReview() {
        var owner = user("OWNER");
        var operator = user("OPERATOR");
        var original = academies.create(owner, details("첫 학원", CONTACT));
        var first = academies.submit(owner, original.id(), 0, 1);
        assertThat(academies.submit(owner, original.id(), 0, 1).id()).isEqualTo(first.id());
        assertThatThrownBy(() -> academies.edit(owner, original.id(), 1L, details("변경", CONTACT), true))
                .isInstanceOf(BusinessException.class);
        reviews.decide(operator, first.id(), 0, 1, decision(ReviewStatus.SUPPLEMENT_REQUESTED));
        var changed = academies.edit(owner, original.id(), 2L, details("두번째 학원", CONTACT), false);
        var second = academies.submit(owner, original.id(), changed.rowVersion(), changed.verificationVersion());
        assertThat(second.roundNo()).isEqualTo(2);
        var before = reviews.open(operator, first.id()).review();
        assertThat(before.snapshot().alias()).isNull();
        assertThat(academies.submitted(owner, original.id(), first.id()).name()).isEqualTo("첫 학원");
        assertThat(reviews.history(operator, second.id(), null, 10).items()).hasSize(2);
        assertThat(before.snapshot().name()).isEqualTo("첫 학원");
        assertThat(reviews.open(operator, second.id()).review().rootCaseId()).isEqualTo(before.id());
        assertThat(academies.history(owner, original.id(), second.id(), 1).items().getFirst().id()).isEqualTo(first.id());
        reviews.decide(operator, second.id(), 0, second.academyVersion(), decision(ReviewStatus.APPROVED));
        var approved = academies.get(owner, original.id());
        var contact = academies.edit(owner, original.id(), approved.rowVersion(),
                details("두번째 학원", "01012340000"), false);
        assertThat(contact.status()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(contact.infoVersion()).isEqualTo(approved.infoVersion() + 1);
        assertThat(contact.verificationVersion()).isEqualTo(approved.verificationVersion());
        var renamed = academies.edit(owner, original.id(), contact.rowVersion(),
                new AcademyDetails("별관", "두번째 학원", "4719000000", "예시로 1", "01012340000",
                        "0000000000", "테스트", LocalDate.of(2020, 1, 1)), false);
        assertThat(renamed.status()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(academies.history(owner, original.id(), null, 10).items()).hasSize(2);
        var next = details("이전 학원", CONTACT);
        assertThatThrownBy(() -> academies.edit(owner, original.id(), renamed.rowVersion(), next, false))
                .isInstanceOf(BusinessException.class);
        assertThat(academies.edit(owner, original.id(), renamed.rowVersion(), next, true).status())
                .isEqualTo(ReviewStatus.PENDING);
        assertThatThrownBy(() -> academies.delete(owner, original.id(), renamed.rowVersion() + 1))
                .isInstanceOf(BusinessException.class);
    }

    /** 반려 뒤 동시 신청은 한 묶음만 만들며, 재전송으로 유형과 회차가 달라지지 않는다. */
    @Test
    void concurrentReapplicationKeepsOneReceipt() throws Exception {
        var owner = user("OWNER");
        var academy = academies.create(owner, details("동시 신청 학원", CONTACT));
        var first = academies.submit(owner, academy.id(), 0, 1);
        reviews.decide(user("OPERATOR"), first.id(), 0, first.academyVersion(), decision(ReviewStatus.REJECTED));
        long expected = academies.get(owner, academy.id()).rowVersion();
        var barrier = new CyclicBarrier(2);
        Callable<AcademyService.Receipt> submit = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                return academies.submit(owner, academy.id(), expected, 1);
            } catch (org.springframework.dao.OptimisticLockingFailureException conflict) {
                // 이미 대기 중인 같은 요청을 재전송하면 최초 접수증을 돌려준다.
                return academies.submit(owner, academy.id(), expected, 1);
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(submit);
            var b = pool.submit(submit);
            var receipt = a.get(10, TimeUnit.SECONDS);
            assertThat(receipt.verificationType()).isEqualTo(VerificationType.REAPPLICATION);
            assertThat(receipt.roundNo()).isOne();
            assertThat(b.get(10, TimeUnit.SECONDS).id()).isEqualTo(receipt.id());
            assertThat(academies.submit(owner, academy.id(), expected, 1).id()).isEqualTo(receipt.id());
        }
        assertThat(academies.history(owner, academy.id(), null, 10).items()).hasSize(2);
    }

    /** 최초·재검수·반려 후 재신청의 보완과 반복 재검수를 양쪽 화면에서 대조한다. */
    @Test
    void sameSevenRoundsForOwnerAndOperator() throws Exception {
        var owner = user("OWNER");
        var operator = user("OPERATOR");
        var school = academies.create(owner, details("본점", CONTACT));
        String token = bearer(owner.id());
        String admin = bearer(operator.id());
        String path = ACADEMIES + "/" + school.id() + "/verifications";

        var first = apply(token, path, 0, 1, "INITIAL", 1);
        reviews.decide(operator, first, 0, 1, decision(ReviewStatus.SUPPLEMENT_REQUESTED));
        var second = apply(token, path, 2, 1, "INITIAL", 2);
        reviews.decide(operator, second, 0, 3, decision(ReviewStatus.APPROVED));

        // 학원명과 소재지 변경은 별도 신청 버튼을 누르지 않아도 곧바로 접수된다.
        var change = academies.edit(owner, school.id(), 4L, details("새 학원", CONTACT), true);
        var third = academies.history(owner, school.id(), null, 1).items().getFirst().id();
        reviews.decide(operator, third, 0, change.rowVersion(), decision(ReviewStatus.SUPPLEMENT_REQUESTED));
        var fourth = apply(token, path, 6, 2, "REVERIFICATION", 2);
        reviews.decide(operator, fourth, 0, 7, decision(ReviewStatus.REJECTED));

        var fifth = apply(token, path, 8, 2, "REAPPLICATION", 1);
        reviews.decide(operator, fifth, 0, 9, decision(ReviewStatus.SUPPLEMENT_REQUESTED));
        var sixth = apply(token, path, 10, 2, "REAPPLICATION", 2);
        reviews.decide(operator, sixth, 0, 11, decision(ReviewStatus.APPROVED));
        var moved = new AcademyDetails("본원", "새 학원", "4719000000", "이전로 2", CONTACT,
                "0000000000", "테스트", LocalDate.of(2020, 1, 1));
        academies.edit(owner, school.id(), 12L, moved, true);
        var last = academies.history(owner, school.id(), null, 1).items().getFirst().id();

        var history = List.of(
                new Round(last, last, "REVERIFICATION", 1, "PENDING"),
                new Round(sixth, fifth, "REAPPLICATION", 2, "APPROVED"),
                new Round(fifth, fifth, "REAPPLICATION", 1, "SUPPLEMENT_REQUESTED"),
                new Round(fourth, third, "REVERIFICATION", 2, "REJECTED"),
                new Round(third, third, "REVERIFICATION", 1, "SUPPLEMENT_REQUESTED"),
                new Round(second, first, "INITIAL", 2, "APPROVED"),
                new Round(first, first, "INITIAL", 1, "SUPPLEMENT_REQUESTED"));
        assertHistory(token, path, history);
        assertHistory(admin, ADMIN + "/" + last + "/history", history);
        for (var row : history) {
            mvc.perform(get(ADMIN + "/" + row.id()).header("Authorization", admin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.review.verificationType").value(row.type()))
                    .andExpect(jsonPath("$.review.roundNo").value(row.number()))
                    .andExpect(jsonPath("$.review.rootCaseId").value(row.root().toString()));
        }
        mvc.perform(get(ADMIN).param("size", "50").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == '" + last + "')].verificationType",
                        contains("REVERIFICATION")));
    }

    /** 두 이력 화면과 검수 상세에서 공통으로 확인할 회차별 기대값이다. */
    private record Round(UUID id, UUID root, String type, int number, String status) {}

    /** 회차별 사유는 조회할 수 있지만 운영 메모와 심사자는 이력에서 제외한다. */
    private void assertHistory(String token, String path, List<Round> history) throws Exception {
        var response = mvc.perform(get(path).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(history.size()));
        for (int i = 0; i < history.size(); i++) {
            var row = history.get(i);
            String item = "$.items[" + i + "]";
            response.andExpect(jsonPath(item + ".id").value(row.id().toString()))
                    .andExpect(jsonPath(item + ".verificationType").value(row.type()))
                    .andExpect(jsonPath(item + ".roundNo").value(row.number()))
                    .andExpect(jsonPath(item + ".status").value(row.status()))
                    .andExpect(jsonPath(item + ".internalNote").doesNotHaveJsonPath())
                    .andExpect(jsonPath(item + ".reviewer").doesNotHaveJsonPath());
        }
    }

    /** 원장은 두 버전만 보내며, 서버가 계산한 유형과 회차를 접수증에서 확인한다. */
    private UUID apply(String token, String path, long row, int version, String type, int round) throws Exception {
        var response = mvc.perform(post(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"rowVersion":%d,"verificationVersion":%d}
                                """.formatted(row, version)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationType").value(type))
                .andExpect(jsonPath("$.roundNo").value(round))
                .andReturn().getResponse();
        return UUID.fromString(JsonPath.read(response.getContentAsString(), "$.id"));
    }

    /** 동시 심사와 중복 이벤트에도 알림과 발송 대기는 한 건씩만 생성한다. */
    @Test
    void concurrentDecisionsLeaveOneResultAndOneDelivery() throws Exception {
        var owner = user("OWNER");
        // 검수 결과는 필수 안내이므로 선택 메일 수신을 꺼도 생성한다.
        db.update("update account set notify_email=false where id=?", owner.id());
        var operator = user("OPERATOR");
        var academy = academies.create(owner, details("테스트", CONTACT));
        var ticket = academies.submit(owner, academy.id(), 0, 1);
        var barrier = new CyclicBarrier(2);
        Callable<Boolean> decide = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                reviews.decide(operator, ticket.id(), 0, 1, decision(ReviewStatus.APPROVED));
                return true;
            } catch (BusinessException | org.springframework.dao.OptimisticLockingFailureException stale) {
                return false;
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(decide);
            var second = pool.submit(decide);
            assertThat(first.get()).isNotEqualTo(second.get());
        }
        transactions.executeWithoutResult(tx -> notifications.decided(owner.id(), ticket.id()));
        assertThat(db.queryForObject("""
                select count(*) from notification n join notification_delivery d on n.id = d.notification_id
                where n.verification_id=? and d.delivery_state='PENDING'
                """, Integer.class, ticket.id())).isOne();
    }

    /** 한 원장이 여러 학원을 관리하고 비어 있는 초안만 삭제할 수 있다. */
    @Test
    void draftAndPagination() {
        var owner = user("OWNER");
        var draft = academies.create(owner, new AcademyDetails(null, null, null, null, null, null, null, null));
        assertThatThrownBy(() -> academies.submit(owner, draft.id(), 0, 1)).isInstanceOf(BusinessException.class);
        academies.create(owner, details("다른 곳", CONTACT));
        var page = academies.owned(owner, null, 1);
        assertThat(academies.owned(owner, UUID.fromString(page.nextCursor()), 1).items()).hasSize(1);
        academies.delete(owner, draft.id(), 0L);
        assertThat(academies.owned(owner, null, 10).items()).hasSize(1);
        assertThatThrownBy(() -> new Verification.Decision(ReviewStatus.APPROVED, false, true, true, "완료", null))
                .isInstanceOf(BusinessException.class);
    }

    /** 처리 직후 오류가 나면 결과·감사·발송 대기가 함께 취소된다. */
    @Test
    void reviewFailureRollsBackSideEffects() {
        var owner = user("OWNER");
        var operator = user("OPERATOR");
        var academy = academies.create(owner, details("테스트", CONTACT));
        var ticket = academies.submit(owner, academy.id(), 0, 1);
        transactions.executeWithoutResult(tx -> {
            reviews.decide(operator, ticket.id(), 0, 1, decision(ReviewStatus.REJECTED));
            tx.setRollbackOnly();
        });
        assertThat(academies.get(owner, academy.id()).status()).isEqualTo(ReviewStatus.PENDING);
        assertThat(db.queryForObject("select count(*) from notification where verification_id=?",
                Integer.class, ticket.id())).isZero();
        assertThat(db.queryForObject("select count(*) from audit_event where target_id=?",
                Integer.class, ticket.id())).isZero();
    }

    /** 실제 DB에 저장한 테스트 계정이다. */
    private CurrentUser user(String role) {
        return new CurrentUser(member(role), role);
    }

    /** 같은 값으로 입력 조건을 바꿔 볼 수 있는 가상의 학원이다. */
    private AcademyDetails details(String name, String contact) {
        return new AcademyDetails("본원", name, "4719000000", "예시로 1", contact, "0000000000",
                "테스트", LocalDate.of(2020, 1, 1));
    }

    /** 검수 결과 사유와 내부 기록을 나눈다. */
    private Verification.Decision decision(ReviewStatus status) {
        return new Verification.Decision(status, true, true, true, "확인 결과", "내부 메모");
    }
}
