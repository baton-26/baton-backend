package baton.batonback.job.domain;

import java.util.List;
import java.util.UUID;

/** 원장의 변경 요청에서 사용하는 초안 저장소다. */
public interface JobDraftRepository {

    /** 원장 소유의 공고 중 수정·삭제가 가능한 초안만 가져온다. */
    JobDraft get(UUID id, List<UUID> academyIds);

    /** 새 공고를 저장하고 DB에서 발급한 번호를 포함해 반환한다. */
    JobDraft add(JobDraft draft);

    /** 현재 트랜잭션에서 읽은 초안을 갱신하고 최신 잠금 버전을 반환한다. */
    JobDraft update(JobDraft draft);

    /** 본문과 하위 조건을 함께 삭제한다. */
    void delete(JobDraft draft);

    /** 삭제하려는 학원에 공고가 하나라도 남았는지 확인한다. */
    boolean existsForAcademy(UUID academyId);
}
