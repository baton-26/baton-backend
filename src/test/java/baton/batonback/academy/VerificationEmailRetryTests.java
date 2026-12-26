package baton.batonback.academy;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.academy.application.command.AcademyReviewService;
import baton.batonback.academy.application.command.AcademyService;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.Verification;
import baton.batonback.notification.application.command.EmailDispatch;
import baton.batonback.platform.CurrentUser;
import baton.batonback.platform.NotificationMail;
import baton.batonback.platform.NotificationMail.Result;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 학원 검수 결과의 필수 안내도 재시도 때마다 계정과 인증된 주소를 확인한다. */
@TestPropertySource(properties = "baton.notification.email.retry-delays=PT7S")
class VerificationEmailRetryTests extends AuthenticatedApiSupport {

    @Autowired private AcademyService academies;
    @Autowired private AcademyReviewService reviews;
    @Autowired private EmailDispatch dispatch;
    @MockitoBean private NotificationMail sender;
    @MockitoSpyBean private Clock clock;

    /** 선택 이메일은 모두 껐다. 첫 실패 뒤 수신 자격에 따라 발송 또는 제외하고 내부 사유는 공개하지 않는다. */
    @ParameterizedTest
    @CsvSource({"ACTIVE,SENT,2", "SUSPENDED,SKIPPED,1", "UNVERIFIED,SKIPPED,1"})
    void rechecksRequiredEmail(String eligibility, String result, int attempts) {
        var since = Instant.now().minusSeconds(1);
        var owner = new CurrentUser(member("OWNER"), "OWNER");
        var operator = new CurrentUser(member("OPERATOR"), "OPERATOR");
        db.update("""
                update account set notify_email=false, notify_new_match=false, notify_interview_change=false
                where id=?
                """, owner.id());
        var info = new AcademyDetails("본원", "테스트학원", "4719000000", "예시로 1",
                "054-000-0000", "0000000000", "테스트", LocalDate.of(2020, 1, 1));
        var academy = academies.create(owner, info);
        var ticket = academies.submit(owner, academy.id(), 0, 1);
        reviews.decide(operator, ticket.id(), 0, 1,
                new Verification.Decision(ReviewStatus.APPROVED, true, true, true, "확인 결과", "내부 메모"));

        var first = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(2);
        doReturn(first).when(clock).instant();
        when(sender.send(anyString(), anyString(), anyString()))
                .thenReturn(Result.TEMPORARY_FAILURE, Result.ACCEPTED);
        dispatch.run(since, 20);
        if ("SUSPENDED".equals(eligibility)) db.update("update account set status='SUSPENDED' where id=?", owner.id());
        if ("UNVERIFIED".equals(eligibility)) db.update("update account set email_verified_at=null where id=?", owner.id());

        doReturn(first.plusSeconds(6)).when(clock).instant();
        dispatch.run(since, 20);
        verify(sender).send(anyString(), anyString(), anyString());
        doReturn(first.plusSeconds(7)).when(clock).instant();
        dispatch.run(since, 20);
        verify(sender, times(attempts)).send(address(owner.id()), "[바톤] 학원 인증 결과가 도착했어요",
                "내 학원에서 검수 결과를 확인해 주세요.");
        verifyNoMoreInteractions(sender);
        assertThat(db.queryForObject("""
                select d.delivery_state from notification n join notification_delivery d on d.notification_id=n.id
                where n.verification_id=? and n.recipient_id=? and d.attempt_count=?
                """, String.class, ticket.id(), owner.id(), attempts)).isEqualTo(result);
    }
}
