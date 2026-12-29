package baton.batonback.matching.application.query;

import java.time.Duration;

/** 운영자가 처리할 업무의 표시 이름, 이동 화면과 긴급 기준이다. */
public enum WorkType {
    VERIFICATION("학원 검수", "VERIFICATION_DETAIL", 24),
    RECOMMENDATION_WAITING("추천 대기", "JOB_DETAIL", 24),
    SCHEDULE_DELAYED("일정 지연", "MATCH_DETAIL", 24),
    HIRING_DISPUTE("채용 이의", "HIRING_DISPUTES", 24),
    REPORT("미처리 신고", "REPORT_DETAIL", 1),
    EMAIL_FAILURE("이메일 발송 실패", "FAILED_EMAILS", 1);

    private final String label;
    private final String destination;
    private final Duration threshold;

    /** 대기 시작 시각에 더하는 시간은 화면마다 달라지지 않도록 한 곳에서 정의한다. */
    WorkType(String label, String destination, int hours) {
        this.label = label;
        this.destination = destination;
        this.threshold = Duration.ofHours(hours);
    }

    /** 이전에 공개한 상세 또는 전용 목록으로 이동한다. */
    String destination() {
        return destination;
    }

    /** 이 시간이 경과한 순간부터 긴급으로 집계한다. */
    Duration threshold() {
        return threshold;
    }

    /** 원문 검색 없이 업무명으로 찾을 수 있다. */
    boolean matches(String keyword) {
        return label.contains(keyword) || name().contains(keyword);
    }
}
