package baton.batonback.academy.application.query;

import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.VerificationType;
import baton.batonback.shared.Slice;
import java.time.Instant;
import java.util.UUID;

/** 목록에는 사업자 정보와 연락처 또는 운영 메모를 넣지 않는다. */
public interface AcademyLists {

    /** 원장이 등록한 학원만 찾는다. */
    Slice<Summary> owned(UUID owner, UUID cursor, int size);

    /** 검수 목록은 신청 번호와 상태만 제공한다. */
    Slice<Ticket> queue(ReviewStatus status, UUID cursor, int size);

    /** 원장이 결과를 볼 수 있도록 회차와 공개 사유만 읽는다. */
    Slice<Outcome> history(UUID academy, UUID cursor, int size);

    /** 원장 화면에서만 쓰는 학원 전환용 자료다. */
    record Summary(UUID id, String alias, String name, ReviewStatus status, long rowVersion) {

        /** 학원명과 별칭은 출력하지 않는다. */
        @Override
        public String toString() {
            return "Summary[가림]";
        }
    }

    /** 운영자는 별도의 열람 절차를 거쳐야 신청 원문을 볼 수 있다. */
    record Ticket(UUID id, VerificationType verificationType, int roundNo, Instant submittedAt,
            ReviewStatus status, long rowVersion) {}

    /** 원장과 운영자가 함께 보는 이력에는 내부 메모와 심사자 정보를 넣지 않는다. */
    record Outcome(UUID id, VerificationType verificationType, int roundNo, Instant submittedAt,
            ReviewStatus status, String reason) {

        /** 사유는 출력하지 않는다. */
        @Override
        public String toString() {
            return "Outcome[가림]";
        }
    }
}
