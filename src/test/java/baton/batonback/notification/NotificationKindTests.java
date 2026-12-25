package baton.batonback.notification;

import baton.batonback.notification.api.MatchNotifications.InterviewNotice;
import baton.batonback.notification.api.SafetyNotifications.Notice;
import baton.batonback.notification.domain.inbox.NotificationKind;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 알림 생성 코드가 늘어날 때 회원용 안내에서 누락되는 종류를 찾는다. */
class NotificationKindTests {

    /** 면접·신고 처리에서 실제로 발생하는 알림에 회원용 문구가 있어야 한다. */
    @Test
    void coversAllPublishedEnumNames() {
        for (var notice : InterviewNotice.values()) {
            assertThat(NotificationKind.from(notice.name()).category()).isEqualTo(NotificationKind.Category.INTERVIEW);
        }
        for (var notice : Notice.values()) {
            assertThat(NotificationKind.from(notice.name()).name()).isEqualTo(notice.name());
        }
        for (var kind : NotificationKind.values()) {
            assertThat(kind.title()).isNotBlank();
            assertThat(kind.summary()).isNotBlank();
        }
    }

    /** 알 수 없는 사건 이름과 내부 값이 제목이나 요약에 섞이지 않는다. */
    @Test
    void usesGenericCopyForUnknownCodes() {
        assertThat(NotificationKind.from("UNPUBLISHED_KIND")).isEqualTo(NotificationKind.SERVICE_NOTICE);
    }
}
