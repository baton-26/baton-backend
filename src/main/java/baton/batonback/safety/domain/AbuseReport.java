package baton.batonback.safety.domain;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.UUID;

/** 신고 시점의 대상과 사본은 처리 결과가 바뀌어도 다시 쓰지 않는다. */
public record AbuseReport(UUID id, String number, UUID reporter, Submission submission,
        UUID targetAccount, UUID targetJob, String snapshot, Instant createdAt) {

    /** 무엇을 신고하는지와 어떤 문제가 있었는지를 구분한다. */
    public enum Category { JOB_CONTENT, PROFILE_CONTENT, OTHER }

    /** 운영자가 확인할 신고 유형이다. 유형에 따라 자동으로 처분하지 않는다. */
    public enum Type { FALSE_JOB, FALSE_PROFILE, NO_SHOW, HARASSMENT, PRIVACY_MISUSE, SPAM_FRAUD, OTHER }

    /** 같은 요청 번호의 재전송 여부는 신고자가 직접 보낸 항목으로만 판단한다. */
    public record Submission(UUID requestId, UUID caseId, UUID roundId, Category category, Type type, String reason) {

        /** 빈 내용과 지나치게 긴 신고를 거절하고 앞뒤 공백만 정리한다. */
        public Submission {
            if (requestId == null || caseId == null || roundId == null || category == null || type == null
                    || reason == null || reason.isBlank() || reason.length() > 2000) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
            reason = reason.strip();
        }

        /** 본인 공고나 프로필에 대한 허위 신고를 상대에게 돌릴 수 없다. */
        public void validate(boolean owner) {
            if (owner && (category == Category.JOB_CONTENT || type == Type.FALSE_JOB)
                    || !owner && (category == Category.PROFILE_CONTENT || type == Type.FALSE_PROFILE)) {
                throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
            }
        }
    }

    /** 구인 내용은 구인 자체, 프로필과 기타 행위는 해당 매칭의 상대 계정을 가리킨다. */
    public static AbuseReport submit(UUID reporter, Submission input, UUID peer, UUID job,
            String number, String snapshot, Instant at) {
        boolean jobContent = input.category() == Category.JOB_CONTENT;
        return new AbuseReport(UUID.randomUUID(), number, reporter, input,
                jobContent ? null : peer, jobContent ? job : null, snapshot, at);
    }

    /** 이미 사용한 요청 키로 내용을 바꿔서 다시 보내면 기존 접수 번호를 돌려주지 않는다. */
    public void requireSame(Submission request) {
        if (!submission.equals(request)) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
    }
}
