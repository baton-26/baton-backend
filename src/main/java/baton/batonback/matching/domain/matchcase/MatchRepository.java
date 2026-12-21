package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 매칭과 회차 및 진행 이력의 변경 창구다. */
public interface MatchRepository {

    /** 정기 실행이 이미 진행 중이면 대기하지 않는다. */
    boolean tryStartSweep();

    /** 응답 대기와 면접 전 매칭만 센다. */
    long occupied(UUID job);

    /** 기존 매칭을 잠그고 마지막 회차 번호만 읽는다. */
    Optional<MatchCase> lock(UUID job, UUID instructor);

    /** 신규 조합이나 매칭 번호가 중복되면 false를 반환한다. */
    boolean save(Recommendation recommendation, boolean first);

    /** 강사 한 명이 응답 중인 추천의 공고를 매칭 ID 순으로 반환한다. */
    List<UUID> respondingJobs(UUID instructor);

    /** 해당 학원의 공고에 응답 중인 강사를 잠금 순서대로 확인한다. */
    List<UUID> respondingInstructors(List<UUID> jobs);

    /** 학원 제외로 응답을 닫고 알림 중복 방지에 쓸 회차 ID를 돌려준다. */
    UUID closeExcluded(MatchCase closed, Instant now);
}
