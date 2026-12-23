package baton.batonback.safety.domain;

import java.util.Optional;
import java.util.UUID;

/** 신고를 고유하게 접수하고 당시의 사본을 보존한다. */
public interface ReportRepository {

    /** 첫 요청과 재시도를 한 회원·요청 번호 단위에서 직렬화한다. */
    Optional<AbuseReport> previous(UUID reporter, UUID requestId);

    /** 한국 시간의 연도와 해당 연도 순번을 조합한다. */
    String nextNumber(int year);

    /** 사본과 함께 미처리 신고를 한 건 저장한다. */
    void insert(AbuseReport report);
}
