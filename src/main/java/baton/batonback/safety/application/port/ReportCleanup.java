package baton.batonback.safety.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 신고와 해당 신고에서 파생된 제재의 파기 대상만 잠근다. */
public interface ReportCleanup {

    /** 종결 후 원문과 그 사본을 없애고 파기한 신고 및 정지 해제 사유 수를 반환한다. */
    int eraseContent(Instant before, Instant now);

    /** 종결과 정지 효력이 모두 기한을 지난 건을 선택한다. */
    List<UUID> lockExpired(Instant before);

    /** 처리 결과와 제재를 함께 지운다. */
    void delete(List<UUID> ids);

    /** 외래 키로 보호 중인 매칭을 반환한다. */
    Set<UUID> retainedCases(List<UUID> cases);
}
