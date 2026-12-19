package baton.batonback.region;

import baton.batonback.DataStoreTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 지역 목록 조회 API를 실제 PostgreSQL의 초기 데이터로 검사한다.
 *
 * <p>로그인 기능이 아직 없으므로 로그인한 요청은 테스트용 사용자로 흉내 낸다.
 * 보안 필터와 공통 오류 처리는 실제 구성 그대로 거친다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(DataStoreTestConfiguration.class)
class RegionApiTests {

    private static final String REGIONS = "/api/v1/regions";
    private static final String GYEONGBUK = "4700000000";
    private static final String GUMI = "4719000000";

    @Autowired
    private MockMvc mockMvc;

    /** 로그인하지 않은 요청은 지역 목록을 받지 못하고 401로 답한다. */
    @Test
    void requiresLogin() throws Exception {
        mockMvc.perform(get(REGIONS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_LOGIN_REQUIRED"));
    }

    /** 상위 지역을 주지 않으면 시·도 목록을 준다. 시·도의 상위 지역은 필드를 빼지 않고 null로 준다. */
    @Test
    void listsProvincesWithoutParent() throws Exception {
        getRegions(null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(GYEONGBUK))
                .andExpect(jsonPath("$.items[0].name").value("경상북도"))
                .andExpect(jsonPath("$.items[0].level").value("SIDO"))
                .andExpect(jsonPath("$.items[0]", hasKey("parentId")))
                .andExpect(jsonPath("$.items[0].parentId").value(nullValue()));
    }

    /** 시·도 코드를 넘기면 그 아래 시·군·구 목록을 준다. */
    @Test
    void listsCitiesOfProvince() throws Exception {
        getRegions(GYEONGBUK)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].id").value(GUMI))
                .andExpect(jsonPath("$.items[0].name").value("구미시"))
                .andExpect(jsonPath("$.items[0].level").value("SIGUNGU"))
                .andExpect(jsonPath("$.items[0].parentId").value(GYEONGBUK));
    }

    /** 시·군·구 코드를 넘기면 그 아래 읍·면·동을 나누지 않고 한 번에, 이름의 가나다순으로 준다. */
    @Test
    void listsAllDistrictsOfCityInNameOrder() throws Exception {
        getRegions(GUMI)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(38)))
                .andExpect(jsonPath("$.items[*].level", everyItem(is("EUPMYEONDONG"))))
                .andExpect(jsonPath("$.items[*].parentId", everyItem(is(GUMI))))
                .andExpect(jsonPath("$.items[0].name").value("거의동"))
                .andExpect(jsonPath("$.items[1].name").value("고아읍"))
                .andExpect(jsonPath("$.items[2].name").value("공단동"))
                .andExpect(jsonPath("$.items[37].name").value("황상동"))
                .andExpect(jsonPath("$.items[37].id").value("4719012100"));
    }

    /**
     * 응답 모양은 다른 목록 API와 같고 {@code nextCursor}는 필드를 둔 채 null로 준다.
     * 항목에는 화면이 쓰는 네 값만 담는다.
     */
    @Test
    void usesCommonListShape() throws Exception {
        getRegions(GYEONGBUK)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.*", hasSize(2)))
                .andExpect(jsonPath("$", hasKey("nextCursor")))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$.items[0].keys()", containsInAnyOrder("id", "name", "level", "parentId")));
    }

    /** 없는 코드이거나 아래 단계가 없는 지역을 넘기면 오류가 아니라 빈 목록을 준다. */
    @Test
    void returnsEmptyListForUnknownOrLowestRegion() throws Exception {
        getRegions("9999999999")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
        getRegions("4719010100")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
    }

    /** 숫자 10자리가 아닌 코드는 조회하지 않고 400과 입력란 오류로 답한다. 입력값은 되돌려 주지 않는다. */
    @Test
    void rejectsMalformedParentId() throws Exception {
        for (String malformed : new String[] {"471900000", "47190000000", "47190000ab", ""}) {
            getRegions(malformed)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                    .andExpect(jsonPath("$.errors", hasSize(1)))
                    .andExpect(jsonPath("$.errors[0].field").value("parentId"))
                    .andExpect(jsonPath("$.errors[0].code").value("PATTERN"))
                    .andExpect(jsonPath("$.errors[0].message").value("지역 코드는 숫자 10자리입니다."));
        }
    }

    /**
     * 로그인한 사용자로 지역 목록을 요청한다.
     *
     * @param parentId 상위 지역 코드. {@code null}이면 쿼리 문자열에 넣지 않는다
     * @return 응답을 검사할 수 있는 결과
     */
    private ResultActions getRegions(String parentId) throws Exception {
        var request = get(REGIONS).with(user("tester"));
        if (parentId != null) {
            request.param("parentId", parentId);
        }
        return mockMvc.perform(request);
    }
}
