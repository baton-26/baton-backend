package baton.batonback.notification;

import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.notification.domain.inbox.NotificationRead;
import baton.batonback.notification.domain.inbox.NotificationRead.Destination;
import baton.batonback.notification.domain.inbox.NotificationRead.Screen;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 저장된 종류에 따라 필요한 식별자만 화면 이동에 쓰는지 확인한다. */
class NotificationReadTests {

    /** 같은 매칭이어도 추천, 일정, 정보 공개와 채용 결과는 별도 화면으로 이동한다. */
    @Test
    void mapsOnlyTheIntendedResource() {
        UUID match = UUID.randomUUID();
        UUID job = UUID.randomUUID();
        UUID review = UUID.randomUUID();
        assertThat(target(NotificationKind.NEW_MATCH, match, null, null))
                .isEqualTo(new Destination(Screen.RECOMMENDATION, match));
        assertThat(target(NotificationKind.SLOT_SELECT_REQUEST, match, null, null))
                .isEqualTo(new Destination(Screen.INTERVIEW, match));
        assertThat(target(NotificationKind.INTERVIEW_PLACE_CHANGED, match, null, null))
                .isEqualTo(new Destination(Screen.DISCLOSURE, match));
        assertThat(target(NotificationKind.HIRING_CONFIRM_REQUEST, match, null, null))
                .isEqualTo(new Destination(Screen.HIRING_RESULT, match));
        assertThat(target(NotificationKind.JOB_AUTO_PAUSED, null, job, null))
                .isEqualTo(new Destination(Screen.JOB_MANAGEMENT, job));
        assertThat(target(NotificationKind.VERIFICATION_RESULT, null, null, review))
                .isEqualTo(new Destination(Screen.ACADEMY_VERIFICATIONS, review));
    }

    /** 종료, 신고, 잘못 연결된 알림에서는 상세 ID를 제공하지 않는다. */
    @Test
    void doesNotFallBackToUnrelatedIds() {
        UUID match = UUID.randomUUID();
        assertThat(target(NotificationKind.MATCH_ENDED, match, null, null))
                .isEqualTo(new Destination(Screen.RECOMMENDATIONS, null));
        assertThat(target(NotificationKind.INTERVIEW_CANCELLED, match, null, null))
                .isEqualTo(new Destination(Screen.INTERVIEWS, null));
        assertThat(target(NotificationKind.REPORT_RESOLVED, null, null, null))
                .isEqualTo(new Destination(Screen.ACCOUNT_PROTECTION, null));
        assertThat(target(NotificationKind.JOB_AUTO_PAUSED, match, null, null)).isNull();
        assertThat(target(NotificationKind.SERVICE_NOTICE, match, null, null)).isNull();
    }

    /** 화면 이동 결정에 쓰이지 않는 값은 고정한다. */
    private Destination target(NotificationKind kind, UUID match, UUID job, UUID verification) {
        return NotificationRead.of(UUID.randomUUID(), Instant.EPOCH, kind, match, job, verification).destination();
    }
}
