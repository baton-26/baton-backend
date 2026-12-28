package baton.batonback.matching.application.query;

import baton.batonback.matching.domain.operation.OperatorNote.Target;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 회원용 안내와 운영자 전용 이력을 서로 다른 자료형으로 조회한다. */
public interface OperatorNoticeViews {

    /** 요청 키, 수신자, 처리자와 내부 메모는 회원 응답에 없다. */
    record Notice(UUID id, UUID jobRequestId, UUID caseId, String message, Instant occurredAt) {

        /** 회원에게 전달된 본문도 일반 로그에는 남기지 않는다. */
        @Override
        public String toString() {
            return "Notice[" + id + "]";
        }
    }

    /** 해당 회원이 실제 수신한 안내만 최근 순으로 읽는다. */
    List<Notice> received(UUID member, Target target, UUID cursor, int limit);
}
