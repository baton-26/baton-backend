package baton.batonback.matching.application.query;

import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.policy.RecommendationRank;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 조회용 내부 계약이다. 회원 번호는 권한 검사에만 사용하며 응답에 싣지 않는다. */
public interface RecommendationViews {

    /** 서버가 확인한 두 당사자 역할만 조회할 수 있다. */
    record Viewer(UUID id, boolean owner) {

        /** 클라이언트가 지정한 필터나 역할을 사용하지 않는다. */
        public static Viewer from(CurrentUser user) {
            return switch (user.role()) {
                case "OWNER" -> new Viewer(user.id(), true);
                case "INSTRUCTOR" -> new Viewer(user.id(), false);
                default -> throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
            };
        }
    }

    /** 전체 순서와 차단 여부를 검사하는 데 필요한 최소 정보다. */
    record Key(UUID matchId, UUID roundId, UUID peer, RecommendationRank rank) {}

    /** 상대의 선택을 읽지 않고 본인 응답과 익명 사본만 담는다. */
    record Content(int matchNo, Instant sentAt, Instant expiresAt, String myIntent, AnonymousSnapshot snapshot) {}

    /** 목록에서는 전체의 정렬 정보만, 상세에서는 해당 매칭 한 건만 조회한다. */
    List<Key> active(Viewer viewer, UUID matchId, Instant now);

    /** 이전 페이지 마지막 회차가 닫힌 뒤에도 당시 순위를 기준으로 이어서 읽는다. */
    Optional<RecommendationRank> cursor(Viewer viewer, UUID roundId);

    /** 접근이 허용된 페이지의 조건만 한 번에 읽는다. */
    Map<UUID, Content> contents(Viewer viewer, List<UUID> rounds);

    /** 재확인 회차에서만 바로 이전에 대체된 조건을 복원한다. */
    Optional<Previous> previous(Viewer viewer, UUID roundId);

    /** 직전의 응답이나 회원 번호는 포함하지 않는다. */
    record Previous(String changedSide, AnonymousSnapshot snapshot) {}
}
