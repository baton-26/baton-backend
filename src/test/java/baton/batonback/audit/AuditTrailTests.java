package baton.batonback.audit;

import baton.batonback.AuthenticatedApiSupport;
import baton.batonback.audit.api.AuditTrail;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 PostgreSQL에서 업무 처리와 감사 기록의 원자성을 확인한다. */
class AuditTrailTests extends AuthenticatedApiSupport {

    @Autowired private AuditTrail audit;
    @Autowired private TransactionTemplate transactions;

    /** 별도 트랜잭션으로 성공한 것처럼 기록하지 않는다. */
    @Test
    void onlyCommitsWithBusinessOperation() {
        UUID target = UUID.randomUUID();
        var event = new AuditTrail.Event(member("OPERATOR"), AuditTrail.Target.VERIFICATION_CASE, target,
                AuditTrail.Action.VIEW_PRIVATE, AuditTrail.Purpose.ACADEMY_VERIFICATION, AuditTrail.Result.SUCCESS);
        assertThatThrownBy(() -> audit.record(event)).isInstanceOf(IllegalTransactionStateException.class);
        transactions.executeWithoutResult(tx -> {
            audit.record(event);
            tx.setRollbackOnly();
        });
        assertThat(count(target)).isZero();
        transactions.executeWithoutResult(tx -> audit.record(event));
        assertThat(count(target)).isOne();
    }

    /** 동일 대상의 행 수만 센다. */
    private int count(UUID target) {
        return db.queryForObject("select count(*) from audit_event where target_id=?", Integer.class, target);
    }
}
