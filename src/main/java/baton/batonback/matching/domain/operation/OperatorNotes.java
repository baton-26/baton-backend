package baton.batonback.matching.domain.operation;

import baton.batonback.matching.domain.operation.OperatorNote.Receipt;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 중복 요청 검사부터 수신자 확정까지 같은 업무 트랜잭션으로 처리한다. */
public interface OperatorNotes {

    /** 요청별로 순서를 정하고 이미 같은 내용이 저장됐다면 원래 결과를 돌려준다. */
    Optional<Receipt> previous(UUID actor, OperatorNote note);

    /** 실제 수신자를 기록 당시 그대로 고정한다. 메모에는 수신자가 없다. */
    Receipt append(UUID actor, OperatorNote note, List<UUID> recipients, Instant now);
}
