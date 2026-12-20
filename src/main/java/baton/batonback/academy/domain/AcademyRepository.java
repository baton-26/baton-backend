package baton.batonback.academy.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 학원의 현재 상태와 검수 이력을 갱신하는 저장소다. */
public interface AcademyRepository {

    /** 학원 한 곳을 조회한다. */
    Academy get(UUID id);

    /** 원장 소유 학원을 삭제하기 전에 공고 작성과의 실행 순서를 정한다. */
    Academy forDeletion(UUID id, UUID ownerId);

    /** 새 신청서 한 건을 저장한다. */
    void add(Academy academy, Instant now);

    /** 학원 변경을 반영하고 DB에서 생성한 버전을 반환한다. */
    Academy update(Academy academy, Instant now);

    /** 검수 이력이 없는 초안만 삭제한다. */
    void delete(UUID id);

    /** 해당 학원의 마지막 제출 건을 조회한다. */
    Optional<Verification> latest(UUID academyId);

    /** 새 신청서의 사본을 별도 회차로 추가한다. */
    void submit(Verification review);

    /** 운영자가 요청한 하나의 검수 건을 찾는다. */
    Verification review(UUID id);

    /** 검수 결과를 한 번만 기록한다. */
    void decide(Verification review);
}
