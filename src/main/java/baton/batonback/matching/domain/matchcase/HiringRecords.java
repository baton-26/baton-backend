package baton.batonback.matching.domain.matchcase;

import java.time.Instant;
import java.util.UUID;

/** 매칭 잠금 안에서만 채용 보고와 운영 이력을 갱신한다. */
public interface HiringRecords {

    /** 동일한 입력인지 확인해 모집 종료나 기한 연장을 재실행하지 않는다. */
    boolean repeated(UUID id, UUID actor, Hiring.Report input);

    /** 변경 전후 결과와 처리자를 보존하고 알림에 사용할 사건 번호를 반환한다. */
    UUID report(MatchCase.Current current, Hiring.Report input, Hiring next);

    /** 결정을 보류한 같은 매칭에는 결과 기록을 한 번만 요청한다. */
    boolean remind(UUID id, Instant now);

    /** 강사의 응답이 불가능해 운영자 검토로 돌린 시점을 보존한다. */
    UUID requireReview(UUID id, Hiring review, Instant now);

    /** 강사 확인·자동 확정·이의 접수·최종 결정과 근거를 한 번만 기록한다. */
    UUID decide(UUID id, UUID actor, Hiring.Event type, Hiring hiring, String grounds, Instant now);

    /** 같은 운영자의 동일한 결정만 안전한 재전송으로 처리한다. */
    boolean resolved(UUID id, UUID actor, Hiring.Resolution resolution);
}
