package baton.batonback.matching.web;

import baton.batonback.matching.application.command.RecommendOne;
import baton.batonback.matching.domain.operation.OperatorRecommendation;
import baton.batonback.matching.domain.operation.OperatorRecommendation.Receipt;
import baton.batonback.platform.CurrentUser;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 사용자나 운영자 ID, 추천 등급, 수신자는 서버에서 확정한다. */
@RestController
@RequiredArgsConstructor
class OperatorRecommendationController {

    private final RecommendOne writer;

    /** 후보 비교 결과와 동일한 두 버전 및 이 전송만의 요청 번호를 받는다. */
    record Input(UUID candidateId, Integer jobVersion, Integer instructorVersion, UUID requestId) {

        /** 누락된 버전은 업무 요청 생성 단계에서 거부한다. */
        OperatorRecommendation forJob(UUID job) {
            return new OperatorRecommendation(job, candidateId, jobVersion == null ? 0 : jobVersion,
                    instructorVersion == null ? 0 : instructorVersion, requestId);
        }
    }

    /** 공고와 강사 양쪽에 익명 추천 한 회차를 전송한다. */
    @PostMapping("/api/v1/admin/job-requests/{id}/recommendations")
    @ResponseStatus(HttpStatus.CREATED)
    Receipt send(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @RequestBody Input input) {
        user.require("OPERATOR");
        return writer.send(user, input.forJob(id));
    }
}
