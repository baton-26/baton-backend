package baton.batonback.region.web;

import baton.batonback.region.application.query.RegionListQuery;
import jakarta.validation.constraints.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 지역 선택 목록을 주는 API다. 학원 소재지, 강사 희망 지역, 공고 근무 지역을 고르는 화면이 쓴다.
 *
 * <p>로그인 없이 쓸 수 있는 API가 아니므로 보안 기본 설정에 따라 로그인한 요청만 받는다.
 */
@RestController
@RequestMapping("/api/v1/regions")
class RegionController {

    private final RegionListQuery regionListQuery;

    /**
     * @param regionListQuery 지역 목록 조회
     */
    RegionController(RegionListQuery regionListQuery) {
        this.regionListQuery = regionListQuery;
    }

    /**
     * 한 지역의 바로 아래 단계 지역 목록을 준다. 상위 지역을 주지 않으면 시·도 목록을 준다.
     *
     * <p>없는 코드이거나 아래 단계가 없는 지역(읍·면·동)을 넘기면 오류가 아니라 빈 목록을 준다.
     * 형식이 틀린 코드는 조회하지 않고 400으로 답한다.
     *
     * @param parentId 상위 지역 코드. 법정동코드 10자리. 생략하면 시·도 목록
     * @return 지역 목록. 나누지 않고 한 번에 모두 준다
     */
    @GetMapping
    RegionListResponse list(
            @RequestParam(required = false)
            @Pattern(regexp = "[0-9]{10}", message = "지역 코드는 숫자 10자리입니다.")
            String parentId) {
        if (parentId == null) {
            return RegionListResponse.of(regionListQuery.findTopLevel());
        }
        return RegionListResponse.of(regionListQuery.findChildrenOf(parentId));
    }
}
