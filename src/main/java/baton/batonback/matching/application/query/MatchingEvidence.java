package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.RecommendationViews.Viewer;
import baton.batonback.platform.CurrentUser;
import baton.batonback.safety.api.ReportEvidence;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 신고 시 현재 프로필 대신 원래 추천 화면의 익명 데이터만 다시 구성한다. */
@Component
@RequiredArgsConstructor
class MatchingEvidence implements ReportEvidence {

    private final InterviewViews views;
    private final JsonMapper json;

    /** 원문, 연락처, 상대의 응답과 내부 처리 기록이 들어갈 수 없는 사본 형식이다. */
    private record Snapshot(UUID roundId, int jobVersion, int instructorVersion, String region,
            List<String> subjects, List<String> grades, RecommendationResult.Job job,
            RecommendationResult.Teacher instructor) {}

    /** 회차와 당사자 정보를 대조하고 추천 조회와 같은 공개 항목 변환을 거친다. */
    @Override
    public Evidence capture(CurrentUser user, UUID caseId, UUID roundId) {
        var viewer = Viewer.from(user);
        var parties = views.parties(caseId).filter(p -> viewer.id().equals(viewer.owner() ? p.owner() : p.instructor()))
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var versions = views.versions(caseId, roundId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND));
        var snapshot = views.snapshots(List.of(roundId)).get(roundId);
        var offer = snapshot.offer();
        var visible = new Snapshot(roundId, versions.job(), versions.instructor(), offer.region(),
                offer.subjects(), offer.grades(), RecommendationResult.job(snapshot), RecommendationResult.instructor(snapshot));
        return new Evidence(viewer.owner() ? parties.instructor() : parties.owner(),
                parties.job(), json.writeValueAsString(visible));
    }
}
