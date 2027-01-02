package baton.batonback.notification.application.query;

import baton.batonback.notification.api.OperatorNotifications.CleanupJob;
import baton.batonback.notification.domain.inbox.NotificationKind;
import baton.batonback.notification.domain.inbox.NotificationKind.Category;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.Slice;
import java.time.Instant;
import java.util.UUID;

/** 로그인한 수신자의 알림 목록과 같은 범위의 미읽음 개수를 조회한다. */
public interface NotificationInbox {

    /** 운영자 홈은 일반 알림과 섞이지 않게 개인정보 정리 실패만 요청할 수 있다. */
    enum Scope { ALL, PRIVACY_CLEANUP }

    /** 한 번에 선택할 수 있는 알림함 탭이다. */
    enum Filter { ALL, UNREAD, RECOMMENDATION, INTERVIEW, ACCOUNT }

    /** 상대방, 수신자 또는 내부 사건 식별자를 담지 않는 목록 항목이다. */
    record Item(UUID id, NotificationKind kind, Category category, String title, String summary,
                Instant createdAt, Instant readAt) {

        /** DB의 자유 형식 코드 대신 공개 가능한 알림 정보만 조합한다. */
        public static Item of(UUID id, String code, CleanupJob job, Instant createdAt, Instant readAt) {
            var kind = NotificationKind.from(code);
            String summary = kind == NotificationKind.PRIVACY_CLEANUP_FAILED && job != null
                    ? cleanupSummary(job) : kind.summary();
            return new Item(id, kind, kind.category(), kind.title(), summary, createdAt, readAt);
        }

        /** 작업 이름과 확인할 기록만 안내한다. 과거 알림의 작업은 시각으로 추측하지 않는다. */
        private static String cleanupSummary(CleanupJob job) {
            String task = switch (job) {
                case WITHDRAWALS -> "서버 시작 시 미처리 탈퇴 회원 점검";
                case DISCLOSURES_AND_CONDITIONS -> "공개 동의와 매칭 조건 정리";
                case REPORTS -> "신고 자료 정리";
                case MATCH_RESULTS -> "매칭 결과 정리";
            };
            return task + " 중 오류가 발생했어요. 발생 시각의 서버 기록을 확인해 주세요.";
        }
    }

    /** 마지막으로 확인한 항목 다음부터 최신순으로 조회한다. */
    Slice<Item> list(CurrentUser user, Scope scope, Filter filter, UUID cursor, int size);

    /** 선택한 범위 안에서 탭이나 페이지 크기에 관계없이 센다. */
    long unreadCount(CurrentUser user, Scope scope);
}
