package baton.batonback.matching.application.query;

import baton.batonback.matching.domain.operation.OperatorNote.Target;
import java.time.Instant;
import java.util.List;

/** 상세 열람을 감사한 운영자에게만 제공하는 진행 이력이다. */
public interface OperatorHistory {

    /** 별도 작성 경로로 저장한 두 종류만 본문을 허용한다. */
    record Event(String type, Instant occurredAt, String message) {

        /** 운영 내부 메모는 디버그 문자열에도 넣지 않는다. */
        @Override
        public String toString() {
            return "Event[" + type + ", " + occurredAt + "]";
        }
    }

    /** 대상에 연결된 최근 이력을 조회한다. */
    List<Event> recent(Target target, int limit);
}
