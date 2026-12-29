package baton.batonback.matching.domain.matchcase;

import baton.batonback.matching.domain.matchcase.MatchCase.Recommendation;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 매칭과 회차 및 진행 이력의 변경 창구다. */
public interface MatchRepository {

    /** 한 계정의 모든 상대에 걸친 이용 제한 대상이다. */
    List<UUID> restrictionTargets(UUID member);

    /** 두 계정의 진행 건과 종료 후에도 공개 동의가 남은 건을 매칭 번호순으로 읽는다. */
    List<UUID> restrictionTargets(UUID owner, UUID instructor);

    /** 기존 성사 회차와 일정을 보존하고 면접과 매칭만 제한 종료로 기록한다. */
    void restrictInterview(UUID id, UUID round, Instant now);

    /** 정기 실행이 이미 진행 중이면 대기하지 않는다. */
    boolean tryStartSweep();

    /** 응답 대기와 면접 전 매칭만 센다. */
    long occupied(UUID job);

    /** 기존 매칭을 잠그고 마지막 회차 번호만 읽는다. */
    Optional<MatchCase> lock(UUID job, UUID instructor);

    /** 당사자에게만 잠금 순서상 먼저 필요한 강사 ID를 반환한다. */
    Optional<UUID> participantInstructor(UUID matchId, UUID member);

    /** 매칭 행을 먼저 잠그고 열린 회차 또는 마지막으로 끝난 회차를 가져온다. */
    Optional<MatchCase.Current> lockCurrent(UUID matchId);

    /** 최신 응답, 상태, 진행 이력과 성사된 면접을 한 번만 반영한다. */
    void apply(MatchCase.Current current, MatchCase.Change change, Instant now);

    /** 신규 조합이나 매칭 번호가 중복되면 false를 반환한다. */
    boolean save(Recommendation recommendation, boolean first, UUID operator);

    /** 학원 제외 시 종료할 진행 건이나 유효한 동의가 남은 채용 건의 식별자다. */
    record Ongoing(UUID id, UUID job) {}

    /** 진행 중인 매칭과 동의가 남은 채용 건을 잠금 순서로 가져온다. */
    List<Ongoing> exclusionTargets(UUID instructor);

    /** 학원 식별 정보가 바뀌면 동의가 남은 채용 건의 강사도 재검사한다. */
    List<UUID> instructorsForExclusion(List<UUID> jobs);

    /** 마지막 추천의 성사 결과를 보존한 채 면접 취소로 매칭을 종료한다. */
    void closeInterview(UUID caseId, Instant now);

    /** 한 공고 또는 한 강사의 진행 중 매칭만 ID 순으로 가져온다. */
    List<UUID> activeIds(UUID jobId, UUID instructorId);

    /** 변경하지 않는 미리보기에서 최신 회차를 조회한다. */
    Optional<MatchCase.Current> current(UUID matchId);

    /** 이전 회차를 닫아 중복 활성 회차 없이 새 회차를 저장한다. */
    void replace(MatchCase.Reconfirmation replacement);

    /** 새 조건에서 더 이상 추천할 수 없는 건을 종료한다. */
    void endRecommendation(MatchCase.Current current, boolean restricted, Instant now);
}
