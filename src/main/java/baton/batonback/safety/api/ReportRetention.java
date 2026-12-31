package baton.batonback.safety.api;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 처리 중인 신고와 효력이 남은 제재를 보호하면서 기한이 지난 자료만 파기한다. */
public interface ReportRetention {

    /** 종결 후 30일 원문과 90일 최소 기록을 한 묶음 정리하고 처리 건수를 반환한다. */
    int expire();

    /** 신고에서 참조하는 매칭은 해당 신고를 파기할 때까지 최소 식별자를 보존한다. */
    Set<UUID> retainedCases(List<UUID> cases);
}
