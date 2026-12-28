package baton.batonback.matching.domain.operation;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 하나의 공고나 매칭에 남기는 운영 기록이다. 공개 범위는 사건 종류가 결정한다. */
public record OperatorNote(UUID requestId, Target target, Kind kind, String message) {

    /** 회원 안내와 운영팀 전용 메모를 같은 요청으로 전환할 수 없다. */
    public enum Kind { OPERATOR_NOTICE, INTERNAL_MEMO }

    /** 대상 두 개를 동시에 보내거나 모두 생략할 수 없다. */
    public record Target(UUID jobRequestId, UUID caseId) {

        /** 잘못된 대상 조합을 저장 전에 거부한다. */
        public Target {
            if ((jobRequestId == null) == (caseId == null)) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }

        /** 열람과 감사에 사용할 유일한 대상이다. */
        public UUID id() {
            return jobRequestId != null ? jobRequestId : caseId;
        }
    }

    /** 생성과 재전송 모두 동일한 저장 번호와 시각만 돌려준다. */
    public record Receipt(UUID id, Instant occurredAt) {}

    /** 공백과 제어 문자로만 구성된 요청과 HTML 입력을 거절한다. */
    public OperatorNote {
        if (requestId == null || target == null || kind == null || message == null || message.length() > 1000) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        message = message.strip();
        if (message.replaceAll("[\\p{Z}\\p{Cf}\\s]", "").isEmpty() || message.contains("<") || message.contains(">")
                || message.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
    }

    /** 수신자와 열람 범위를 클라이언트에서 받을 수 없게 한다. */
    public boolean isNotice() {
        return kind == Kind.OPERATOR_NOTICE;
    }

    /** 예외 메시지나 로그에 본문을 남기지 않는다. */
    @Override
    public String toString() {
        return "OperatorNote[" + kind + "]";
    }
}
