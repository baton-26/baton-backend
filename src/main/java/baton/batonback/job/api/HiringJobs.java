package baton.batonback.job.api;

import baton.batonback.platform.CurrentUser;
import java.util.UUID;

/** 채용을 보고한 원장이 선택한 경우에만 모집을 함께 종료한다. */
public interface HiringJobs {

    /** 공고와 소유 학원을 먼저 잠근다. 이 단계에서는 모집 상태를 바꾸지 않는다. */
    void lockForClosing(CurrentUser owner, UUID job);

    /** 매칭에서 최초 보고임을 확인한 뒤 원장이 본 공고 버전을 검사해 종료한다. */
    void close(CurrentUser owner, UUID job, long version);
}
