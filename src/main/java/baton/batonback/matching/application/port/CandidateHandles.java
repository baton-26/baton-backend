package baton.batonback.matching.application.port;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 운영자와 공고에 한정된 임시 후보 번호만 화면에 전달한다. */
public interface CandidateHandles {

    /** 현재 페이지의 강사 순서를 유지해 임시 번호를 일괄 발급한다. */
    List<UUID> issue(UUID operator, UUID job, List<UUID> instructors);

    /** 커서와 상세 조회, 전송에서 같은 범위와 유효 기간을 검사한다. */
    Optional<UUID> resolve(UUID operator, UUID job, UUID handle);
}
