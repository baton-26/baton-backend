package baton.batonback;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 모듈 안의 계층 규칙 세 가지({@code docs/architecture.md} 8장)를 검사한다.
 *
 * <p>애플리케이션을 기동하지 않고 컴파일된 클래스만 읽으므로 DB와 Redis 없이 실행된다.
 * 아직 코드가 없는 계층은 검사할 대상이 없으므로, 대상이 비어 있어도 통과하게 둔다.
 */
class LayerRuleTests {

    /** 모듈들이 놓이는 루트 패키지다. */
    private static final String ROOT = BatonBackApplication.class.getPackageName();

    /** 각 모듈의 계층별 패키지다. {@code *}는 모듈 이름 하나, {@code ..}는 하위 패키지 전체를 뜻한다. */
    private static final String DOMAIN = ROOT + ".*.domain..";
    private static final String APPLICATION = ROOT + ".*.application..";
    private static final String INFRASTRUCTURE = ROOT + ".*.infrastructure..";
    private static final String WEB = ROOT + ".*.web..";

    /** 테스트 코드를 뺀 실행 코드 전체다. 클래스를 읽는 데 시간이 걸려 한 번만 읽는다. */
    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT);

    /**
     * {@code domain}은 Spring과 JPA(Hibernate 포함)에 의존하지 않는다.
     * 규칙을 DB 없이 테스트하고 저장 방식에 끌려가지 않게 하기 위해서다.
     */
    @Test
    void domainDoesNotDependOnSpringOrJpa() {
        noClasses().that().resideInAPackage(DOMAIN)
                .should().dependOnClassesThat()
                .resideInAnyPackage("org.springframework..", "jakarta.persistence..", "org.hibernate..")
                .because("domain 패키지에는 Spring과 JPA의 코드를 쓰지 않는다")
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    /**
     * JPA 엔티티는 다른 모듈의 엔티티를 가리키지 않고 ID 값만 가진다.
     * 한 모듈의 테이블 변경이 다른 모듈을 깨지 않게 하기 위해서다.
     */
    @Test
    void entitiesDoNotReferenceEntitiesOfOtherModules() {
        classes().that().areAnnotatedWith(Entity.class)
                .should(referenceOnlyEntitiesOfOwnModule())
                .because("JPA 엔티티는 다른 모듈의 엔티티를 연관 관계로 가리키지 않는다")
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    /**
     * {@code web}과 {@code infrastructure}는 안쪽({@code application}, {@code domain})으로만 의존한다.
     * 안쪽 계층은 바깥 계층을 모르고, 바깥 계층끼리도 서로 쓰지 않는다.
     */
    @Test
    void layersDependInwardOnly() {
        assertNoDependency(DOMAIN, APPLICATION, INFRASTRUCTURE, WEB);
        assertNoDependency(APPLICATION, INFRASTRUCTURE, WEB);
        assertNoDependency(WEB, INFRASTRUCTURE);
        assertNoDependency(INFRASTRUCTURE, WEB);
    }

    /**
     * 한 계층의 코드가 지정한 계층의 코드를 쓰지 않는지 확인한다.
     *
     * @param from      검사할 계층의 패키지
     * @param forbidden 쓰면 안 되는 계층의 패키지
     */
    private static void assertNoDependency(String from, String... forbidden) {
        noClasses().that().resideInAPackage(from)
                .should().dependOnClassesThat().resideInAnyPackage(forbidden)
                .because("의존 방향은 web → application → domain, infrastructure → application·domain이다")
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    /**
     * 엔티티가 쓰는 다른 엔티티가 모두 같은 모듈에 있는지 확인하는 조건을 만든다.
     *
     * @return 다른 모듈의 엔티티를 쓰는 곳마다 위반으로 기록하는 조건
     */
    private static ArchCondition<JavaClass> referenceOnlyEntitiesOfOwnModule() {
        return new ArchCondition<>("같은 모듈의 JPA 엔티티만 가리킨다") {

            /** 엔티티 하나가 쓰는 클래스를 살펴 다른 모듈의 엔티티를 쓰는 곳을 위반으로 기록한다. */
            @Override
            public void check(JavaClass entity, ConditionEvents events) {
                for (Dependency dependency : entity.getDirectDependenciesFromSelf()) {
                    JavaClass target = dependency.getTargetClass();
                    if (target.isAnnotatedWith(Entity.class) && !moduleOf(target).equals(moduleOf(entity))) {
                        events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                    }
                }
            }
        };
    }

    /**
     * 클래스가 속한 모듈 이름을 구한다.
     *
     * @param javaClass 실행 코드의 클래스
     * @return 루트 패키지 바로 아래 패키지 이름. 루트 패키지에 있는 클래스는 빈 문자열
     */
    private static String moduleOf(JavaClass javaClass) {
        String packageName = javaClass.getPackageName();
        if (!packageName.startsWith(ROOT + ".")) {
            return "";
        }
        String belowRoot = packageName.substring(ROOT.length() + 1);
        int separator = belowRoot.indexOf('.');
        return separator < 0 ? belowRoot : belowRoot.substring(0, separator);
    }
}
