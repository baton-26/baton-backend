package baton.batonback.job.application.port;

import baton.batonback.job.domain.JobDeadline;
import java.time.Instant;
import java.util.List;

/** 여러 서버에서 실행해도 같은 마감 처리가 겹치지 않도록 작업과 공고의 경합을 구별한다. */
public interface JobDeadlines {

    /** 먼저 실행한 서버가 있으면 기다리지 않고 이번 실행을 건너뛴다. */
    boolean tryStart();

    /** 실행 시작 시점까지 마감된 공고를 마감 시각과 ID 순서로 찾는다. */
    List<JobDeadline> due(Instant cutoff, JobDeadline after, int limit);

    /** 조회 뒤에도 같은 버전으로 마감된 모집 중 공고만 중지한다. */
    boolean pauseIfCurrent(JobDeadline job, Instant now);
}
