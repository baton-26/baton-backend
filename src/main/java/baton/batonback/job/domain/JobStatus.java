package baton.batonback.job.domain;

/** 초안은 작성 단계이고, 모집을 종료한 공고는 다시 모집할 수 없다. */
public enum JobStatus {
    DRAFT, OPEN, PAUSED, CLOSED
}
