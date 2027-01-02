package baton.batonback.notification.api;

import java.time.Instant;
import java.util.UUID;

/** 운영자가 보내는 안내와 운영자가 받는 내부 장애 알림을 다룬다. */
public interface OperatorNotifications {

    /** 개인정보 정리 작업별로 기존 로그에서 쓰는 이름을 고정한다. 자유 입력은 받지 않는다. */
    enum CleanupJob {
        WITHDRAWALS("withdrawals"),
        DISCLOSURES_AND_CONDITIONS("disclosures-and-conditions"),
        REPORTS("reports"),
        MATCH_RESULTS("match-results");

        private final String code;

        /** 정리 로그와 사건 키에 같은 작업 코드를 사용한다. */
        CleanupJob(String code) {
            this.code = code;
        }

        /** 작업을 식별하는 고정 코드를 반환한다. */
        public String code() {
            return code;
        }
    }

    /** 공고 또는 매칭 한 곳에만 연결하고 외부 발송 대기를 만들지 않는다. */
    void send(UUID recipient, UUID eventId, UUID jobRequestId, UUID caseId, Instant occurredAt);

    /** 개인정보 정리 실패를 활성 운영자 알림함에 남기고 실제 수신자 수를 반환한다. */
    int privacyCleanupFailed(CleanupJob job, Instant occurredAt);
}
