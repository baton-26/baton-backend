package baton.batonback.region;

import baton.batonback.DataStoreTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Flyway가 실제 PostgreSQL에 만든 {@code region} 테이블과 초기 데이터를 검사한다.
 *
 * <p>첫 버전은 구미 지역만 넣는다. 전국으로 넓히면 건수를 세는 검사를 함께 고친다.
 * 컨텍스트를 한 번만 띄우도록 {@link RegionApiTests}와 같은 구성을 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(DataStoreTestConfiguration.class)
class RegionDataTests {

    private static final String GYEONGBUK = "4700000000";
    private static final String GUMI = "4719000000";

    @Autowired
    private JdbcTemplate jdbc;

    /** 시·도는 경상북도 한 곳이고 상위 지역이 없다. */
    @Test
    void seedHasGyeongbukAsOnlyProvince() {
        List<Map<String, Object>> provinces = jdbc.queryForList(
                "SELECT id, name, parent_id FROM region WHERE level = 'SIDO'");

        assertThat(provinces).hasSize(1);
        assertThat(provinces.getFirst())
                .containsEntry("id", GYEONGBUK)
                .containsEntry("name", "경상북도")
                .containsEntry("parent_id", null);
    }

    /** 시·군·구는 구미시 한 곳이고 경상북도 아래에 있다. */
    @Test
    void seedHasGumiUnderGyeongbuk() {
        List<Map<String, Object>> cities = jdbc.queryForList(
                "SELECT id, name, parent_id FROM region WHERE level = 'SIGUNGU'");

        assertThat(cities).hasSize(1);
        assertThat(cities.getFirst())
                .containsEntry("id", GUMI)
                .containsEntry("name", "구미시")
                .containsEntry("parent_id", GYEONGBUK);
    }

    /**
     * 구미시의 읍·면·동은 38곳(동 30, 읍 3, 면 5)이고 모두 구미시 아래에 있다.
     * 행정표준코드관리시스템에서 조회한 코드와 이름이 그대로 들어갔는지 몇 곳을 골라 확인한다.
     */
    @Test
    void seedHasAllDistrictsOfGumi() {
        Map<String, String> districts = districtNamesById();

        assertThat(districts).hasSize(38);
        assertThat(districts.values().stream().filter(name -> name.endsWith("동"))).hasSize(30);
        assertThat(districts.values().stream().filter(name -> name.endsWith("읍"))).hasSize(3);
        assertThat(districts.values().stream().filter(name -> name.endsWith("면"))).hasSize(5);
        assertThat(districts)
                .containsEntry("4719010100", "원평동")
                .containsEntry("4719013000", "금전동")
                .containsEntry("4719025000", "선산읍")
                .containsEntry("4719036000", "장천면");
        assertThat(count("SELECT count(*) FROM region WHERE level = 'EUPMYEONDONG' AND parent_id <> ?", GUMI))
                .isZero();
    }

    /** 같은 상위 지역 아래에 같은 이름이 두 번 들어가지 않았다. 선택 목록에서 구분할 수 없기 때문이다. */
    @Test
    void namesAreUniqueUnderSameParent() {
        assertThat(count("""
                SELECT count(*) FROM (
                    SELECT parent_id, name FROM region GROUP BY parent_id, name HAVING count(*) > 1
                ) duplicated""")).isZero();
    }

    /**
     * 모든 지역 코드가 법정동코드의 자릿수 구성을 따르고, 상위 지역이 바로 위 단계다.
     *
     * <p>시·도는 앞 2자리, 시·군·구는 앞 5자리, 읍·면·동은 앞 8자리만 쓰고 나머지는 0이다.
     * 아래 단계의 코드는 상위 지역 코드의 앞자리로 시작한다. 리 단위는 넣지 않으므로 끝 2자리는 00이다.
     */
    @Test
    void codesFollowLegalDongStructure() {
        assertThat(count("SELECT count(*) FROM region WHERE level = 'SIDO' AND id !~ '^[0-9]{2}0{8}$'")).isZero();
        assertThat(count("""
                SELECT count(*) FROM region child JOIN region parent ON parent.id = child.parent_id
                WHERE child.level = 'SIGUNGU'
                  AND NOT (parent.level = 'SIDO'
                           AND child.id ~ '^[0-9]{5}0{5}$'
                           AND substr(child.id, 3, 3) <> '000'
                           AND left(child.id, 2) = left(parent.id, 2))""")).isZero();
        assertThat(count("""
                SELECT count(*) FROM region child JOIN region parent ON parent.id = child.parent_id
                WHERE child.level = 'EUPMYEONDONG'
                  AND NOT (parent.level = 'SIGUNGU'
                           AND child.id ~ '^[0-9]{8}00$'
                           AND substr(child.id, 6, 3) <> '000'
                           AND left(child.id, 5) = left(parent.id, 5))""")).isZero();
    }

    /** 정해진 단계 값이 아니면 넣을 수 없다. */
    @Test
    void rejectsUnknownLevel() {
        assertRejected("region_level_check",
                "INSERT INTO region (id, parent_id, name, level) VALUES ('4719099900', ?, '시험', 'RI')", GUMI);
    }

    /** 시·도가 아닌 지역은 상위 지역 없이 넣을 수 없다. */
    @Test
    void rejectsLowerLevelWithoutParent() {
        assertRejected("region_parent_by_level_check",
                "INSERT INTO region (id, parent_id, name, level) VALUES ('4719099900', NULL, '시험', 'EUPMYEONDONG')");
    }

    /** 시·도는 상위 지역을 가질 수 없다. */
    @Test
    void rejectsProvinceWithParent() {
        assertRejected("region_parent_by_level_check",
                "INSERT INTO region (id, parent_id, name, level) VALUES ('9900000000', ?, '시험', 'SIDO')", GYEONGBUK);
    }

    /** 숫자 10자리가 아닌 코드는 넣을 수 없다. */
    @Test
    void rejectsMalformedCode() {
        assertRejected("region_id_format_check",
                "INSERT INTO region (id, parent_id, name, level) VALUES ('47190999', ?, '시험', 'EUPMYEONDONG')", GUMI);
        assertRejected("region_id_format_check",
                "INSERT INTO region (id, parent_id, name, level) VALUES ('47190999AB', ?, '시험', 'EUPMYEONDONG')", GUMI);
    }

    /** 없는 지역을 상위 지역으로 가리킬 수 없다. */
    @Test
    void rejectsUnknownParent() {
        assertRejected("region_parent_id_fkey",
                "INSERT INTO region (id, parent_id, name, level) VALUES ('9999099900', '9999000000', '시험', 'EUPMYEONDONG')");
    }

    /**
     * 구미시의 읍·면·동을 코드와 이름으로 읽는다.
     *
     * @return 지역 코드를 키로, 이름을 값으로 하는 맵
     */
    private Map<String, String> districtNamesById() {
        return jdbc.query("SELECT id, name FROM region WHERE level = 'EUPMYEONDONG'", resultSet -> {
            Map<String, String> names = new TreeMap<>();
            while (resultSet.next()) {
                names.put(resultSet.getString("id"), resultSet.getString("name"));
            }
            return names;
        });
    }

    /**
     * 건수를 세는 SQL을 실행한다.
     *
     * @param sql 한 줄, 한 칸의 숫자를 돌려주는 SQL
     * @param arguments SQL의 자리 표시자에 넣을 값
     * @return 센 건수
     */
    private long count(String sql, Object... arguments) {
        Long counted = jdbc.queryForObject(sql, Long.class, arguments);
        return counted == null ? 0 : counted;
    }

    /**
     * 줄을 넣는 SQL이 지정한 제약에 걸려 거절되는지 확인한다.
     *
     * <p>트랜잭션 없이 실행하므로 거절된 SQL은 아무것도 남기지 않는다.
     * 어떤 제약이 막았는지까지 확인해, 다른 제약에 우연히 걸린 경우를 통과로 보지 않는다.
     *
     * @param constraint 걸려야 하는 제약의 이름
     * @param sql 실행할 INSERT 문
     * @param arguments SQL의 자리 표시자에 넣을 값
     */
    private void assertRejected(String constraint, String sql, Object... arguments) {
        assertThatThrownBy(() -> jdbc.update(sql, arguments))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }
}
