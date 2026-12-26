package baton.batonback.matching;

import baton.batonback.platform.NotificationMail;
import baton.batonback.platform.TransactionalMail;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 두 발송기를 모두 대체하고 Spring 정기 작업과 PostgreSQL 처리만 실행한다. */
@TestPropertySource(properties = {"baton.ses.enabled=true", "baton.notification.email.enabled=true",
        "baton.notification.email.since=2026-01-01T00:00:00Z", "baton.notification.email.delay=PT0.2S"})
class EmailSchedulerTests extends InterviewSupport {

    @MockitoBean private NotificationMail sender;
    @MockitoBean private TransactionalMail verification;

    /** 명령을 직접 호출하지 않아도 커밋된 선택 요청을 작업자가 찾아 전송한다. */
    @Test
    void sendsCommittedNoticeOnSchedule() {
        when(sender.send(anyString(), anyString(), anyString())).thenReturn(NotificationMail.Result.ACCEPTED);
        proposals.propose(owner, id, 1, times, VENUE);
        await().atMost(10, TimeUnit.SECONDS).until(() -> count("""
                select count(*) from notification n join notification_delivery d on d.notification_id=n.id
                where n.case_id=? and n.kind='SLOT_SELECT_REQUEST' and d.delivery_state='SENT'
                """) == 1);
        verify(sender).send(eq(address(teacher)), contains("면접 후보"), anyString());
    }
}
