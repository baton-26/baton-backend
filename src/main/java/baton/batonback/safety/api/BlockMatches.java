package baton.batonback.safety.api;

import baton.batonback.platform.CurrentUser;
import java.util.UUID;

/** 차단 대상의 식별과 매칭 변경은 해당 매칭을 소유한 모듈에 맡긴다. */
public interface BlockMatches {

    /** 서버가 확인한 당사자다. 식별자는 사용자 응답에 포함하지 않는다. */
    record Pair(UUID owner, UUID instructor) {

        /** 원장과 강사 중 차단을 요청한 사람의 상대를 고른다. */
        public UUID other(UUID member) {
            if (member.equals(owner)) return instructor;
            if (member.equals(instructor)) return owner;
            throw new IllegalArgumentException("매칭 참여자가 아닙니다.");
        }
    }

    /** 계정 당사자에게만 종료 예정 건수를 제공한다. 동의한 쪽과 상대 응답은 숨긴다. */
    record Impact(int recommendations, int interviews) {}

    /** 종료된 매칭이라도 실제 참여자만 상대를 차단할 수 있다. */
    Pair participants(CurrentUser user, UUID matchId);

    /** 공고와 학원이 달라도 같은 두 계정의 진행 건을 합산한다. */
    Impact preview(Pair pair);

    /** 추천 생성과 차단 등록을 강사 프로필에서 직렬화한다. */
    void lock(Pair pair);

    /** 차단 저장과 같은 트랜잭션에서 두 회원의 진행 건과 동의를 정리한다. */
    void end(Pair pair, UUID actor);
}
