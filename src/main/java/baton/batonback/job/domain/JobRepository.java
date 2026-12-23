package baton.batonback.job.domain;

import java.util.List;
import java.util.UUID;

/** 초안부터 모집 종료까지 한 공고를 관리하는 저장소다. */
public interface JobRepository {

    /** 원장 본인의 학원에 속하는 공고를 가져온다. */
    JobRequest get(UUID id, List<UUID> academyIds);

    /** 새 공고를 저장하고 DB에서 발급한 번호를 포함해 반환한다. */
    JobRequest add(JobRequest job);

    /** 현재 트랜잭션에서 읽은 공고를 갱신하고 최신 잠금 버전을 반환한다. */
    JobRequest update(JobRequest job);

    /** 상태 변경을 저장한 트랜잭션에 모집 이력을 덧붙인다. */
    void record(JobEvent event);

    /** 본문과 하위 조건을 함께 삭제한다. */
    void delete(JobRequest job);

    /** 삭제하려는 학원에 공고가 하나라도 남았는지 확인한다. */
    boolean existsForAcademy(UUID academyId);

    /** 한 원장 소유의 모집 중·중지 공고를 같은 순서로 잠근다. */
    List<JobRequest> lockRecruiting(List<UUID> academies);

    /** 채용 보고와 동시에 종료할 공고를 매칭보다 먼저 잠근다. */
    void lockForClosing(UUID id, UUID academy);

    /** 조건 변경 전후의 익명 내용만 공고 이력에 남긴다. */
    void recordRevision(JobRequest previous, JobRequest next, UUID owner);

    /** 새 추천과 조건 수정의 순서를 결정한 후 최신 공고를 읽는다. */
    JobRequest lockOwned(UUID id, List<UUID> academyIds);
}
