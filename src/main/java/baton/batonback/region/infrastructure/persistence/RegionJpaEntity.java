package baton.batonback.region.infrastructure.persistence;

import baton.batonback.region.domain.RegionLevel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * {@code region} 테이블의 한 줄, 곧 지역 하나다.
 *
 * <p>지역은 Flyway 스크립트로만 넣고 고치는 기준 데이터다. 애플리케이션이 값을 바꾸지 못하도록
 * 읽기 전용({@link Immutable})으로 두고 값을 바꾸는 메서드를 만들지 않는다.
 */
@Entity
@Table(name = "region")
@Immutable
public class RegionJpaEntity {

    /** 지역 코드. 법정동코드 10자리다. 앞자리 0을 잃지 않도록 문자로 다룬다. */
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private String id;

    /** 상위 지역 코드. 시·도는 상위 지역이 없어 {@code null}이다. */
    @Column(name = "parent_id", updatable = false)
    private String parentId;

    /** 그 단계의 지역 이름. 상위 지역 이름을 붙이지 않는다. 예: 원평동 */
    @Column(name = "name", nullable = false, updatable = false)
    private String name;

    /** 지역 단계 */
    @Enumerated(EnumType.STRING)
    @Column(name = "level", nullable = false, updatable = false)
    private RegionLevel level;

    /** JPA가 조회 결과를 담을 때 쓰는 생성자다. 코드에서 직접 만들지 않는다. */
    protected RegionJpaEntity() {
    }

    /**
     * 지역 코드를 반환한다.
     *
     * @return 법정동코드 10자리
     */
    public String getId() {
        return id;
    }

    /**
     * 상위 지역 코드를 반환한다.
     *
     * @return 상위 지역의 법정동코드. 시·도는 {@code null}
     */
    public String getParentId() {
        return parentId;
    }

    /**
     * 지역 이름을 반환한다.
     *
     * @return 그 단계의 이름
     */
    public String getName() {
        return name;
    }

    /**
     * 지역 단계를 반환한다.
     *
     * @return 시·도, 시·군·구, 읍·면·동 가운데 하나
     */
    public RegionLevel getLevel() {
        return level;
    }
}
