package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.matchcase.Disclosure.Consent;
import baton.batonback.matching.domain.matchcase.Disclosure.End;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 매칭 행을 잠근 뒤 그 안의 동의를 조회·추가·종료한다. */
public interface Disclosures {

    /** 원문 없이 같은 회차에 양측이 확정한 후보와 실제 면접 진행 여부를 확인한다. */
    Optional<Disclosure.Schedule> schedule(UUID caseId);

    /** 권한이 확인된 강사의 명시적인 요청에서만 현재 면접의 별도 장소를 읽는다. */
    String venue(UUID caseId);

    /** 현재 후보의 확정 이력과 장소 변경 횟수다. 원문과 이력 번호를 화면에 노출하지 않는다. */
    record VenueHistory(String confirmation, long changes) {}

    /** 다른 일정의 장소 변경 이력은 비교 대상에서 뺀다. */
    VenueHistory venueHistory(UUID caseId, UUID slotId);

    /** 아직 종료하지 않은 동의만 반환한다. */
    List<Consent> active(UUID id);

    /** 회차와 개인정보 버전이 같아도 종료된 동의 요청을 재사용하지 못하게 한다. */
    long revision(UUID id, Side side);

    /** 주소를 저장하지 않은 장소 변경 이력의 개수를 비교한다. */
    long venueVersion(UUID id);

    /** 같은 매칭에 같은 쪽의 동의를 중복 저장하지 않는다. */
    void add(Consent consent);

    /** 동의를 삭제하지 않고 종료 시각과 사유만 남긴다. */
    void end(UUID consentId, End reason, Instant now);

    /** 계정 정보 변경의 영향을 받는 강사의 매칭을 잠금 순서대로 찾는다. */
    List<UUID> casesForInstructor(UUID instructor);

    /** 학원 정보 변경 및 재검수로 영향을 받는 매칭만 잠금 순서대로 찾는다. */
    List<UUID> casesForJobs(List<UUID> jobs);

    /** 매칭과 면접을 잠근 후 종료할 공개 동의만 잠근다. */
    List<Consent> lockActive(UUID id);
}
