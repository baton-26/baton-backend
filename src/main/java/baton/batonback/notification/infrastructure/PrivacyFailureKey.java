package baton.batonback.notification.infrastructure;

import baton.batonback.notification.api.OperatorNotifications.CleanupJob;
import baton.batonback.notification.domain.inbox.NotificationKind;
import java.util.UUID;

/** 한 작업의 실패 사건을 구분한다. 내부 키나 식별자 원문은 알림 문구에 쓰지 않는다. */
public final class PrivacyFailureKey {

    private static final String PREFIX = NotificationKind.PRIVACY_CLEANUP_FAILED.name() + ":";

    /** 사건 키 변환만 제공한다. */
    private PrivacyFailureKey() { }

    /** 동일한 실패를 받은 운영자들은 키를 공유하고, 같은 작업의 다음 실패에는 새 키를 쓴다. */
    public static String create(CleanupJob job) {
        return PREFIX + job.code() + ":" + UUID.randomUUID();
    }

    /** 예전의 작업 코드 없는 키와 미등록 코드는 공통 안내로 처리한다. */
    public static CleanupJob jobOf(String key) {
        if (key == null || !key.startsWith(PREFIX)) return null;
        for (var job : CleanupJob.values()) {
            if (key.startsWith(job.code() + ":", PREFIX.length())) return job;
        }
        return null;
    }
}
