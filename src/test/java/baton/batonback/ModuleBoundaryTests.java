package baton.batonback;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 모듈 사이의 경계가 아키텍처 문서({@code docs/architecture.md} 2장, 6장)와 같은지 검사한다.
 *
 * <p>루트 패키지 바로 아래 패키지 하나를 모듈 하나로 본다. 애플리케이션을 기동하지 않고
 * 컴파일된 클래스만 읽으므로 DB와 Redis 없이 실행된다.
 */
class ModuleBoundaryTests {

    /**
     * 아키텍처 문서 2장의 표를 옮긴 값이다. 모듈 이름과 그 모듈이 쓸 수 있는 모듈을 담는다.
     * 표를 바꾸면 이 값과 해당 모듈의 {@code package-info.java}를 함께 바꾼다.
     */
    private static final Map<String, Set<String>> USABLE_MODULES = Map.ofEntries(
            entry("shared", Set.of()),
            entry("platform", Set.of("shared")),
            entry("region", Set.of()),
            entry("audit", Set.of()),
            entry("account", Set.of("audit")),
            entry("notification", Set.of("account", "audit")),
            entry("academy", Set.of("account", "region", "audit", "notification")),
            entry("instructor", Set.of("account", "region")),
            entry("safety", Set.of("account", "audit", "notification")),
            entry("job", Set.of("academy", "region", "notification", "audit")),
            entry("matching", Set.of("job", "instructor", "academy", "account", "safety",
                    "notification", "audit", "region")));

    /** 표에 적지 않아도 모든 기능 모듈이 쓸 수 있는 공통 모듈이다. */
    private static final Set<String> COMMON_MODULES = Set.of("shared", "platform");

    /** 실행 코드에서 찾아낸 모듈 구조다. 클래스를 읽는 데 시간이 걸려 한 번만 만든다. */
    private static final ApplicationModules MODULES = ApplicationModules.of(BatonBackApplication.class);

    /**
     * 선언하지 않은 모듈을 쓰는 코드, 다른 모듈의 내부 패키지를 직접 쓰는 코드,
     * 모듈 사이의 순환 의존이 없는지 확인한다.
     */
    @Test
    void modulesRespectDeclaredBoundaries() {
        MODULES.verify();
    }

    /** 루트 패키지 아래에 아키텍처 문서의 표에 없는 모듈이 생기지 않았는지 확인한다. */
    @Test
    void onlyDocumentedModulesExist() {
        assertThat(moduleNames()).isSubsetOf(USABLE_MODULES.keySet());
    }

    /**
     * 모듈마다 {@code package-info.java}에 쓸 수 있는 모듈을 선언했고,
     * 그 선언이 아키텍처 문서의 표와 같은지 확인한다.
     *
     * <p>선언이 없는 모듈은 Spring Modulith가 모든 모듈을 쓸 수 있다고 보기 때문에,
     * 이 검사가 없으면 선언을 빠뜨린 모듈이 경계 검사를 그대로 통과한다.
     */
    @Test
    void declarationsMatchArchitectureDocument() {
        for (String module : moduleNames()) {
            assertThat(USABLE_MODULES).as("아키텍처 문서의 표에 있는 모듈").containsKey(module);
            assertThat(declaredDependencies(module))
                    .as("%s 모듈의 package-info.java 선언", module)
                    .isEqualTo(expectedDependencies(module));
        }
    }

    /**
     * 실행 코드에서 찾아낸 모듈의 이름을 반환한다.
     *
     * @return 루트 패키지 바로 아래 패키지 이름 목록
     */
    private static List<String> moduleNames() {
        return MODULES.stream()
                .map(module -> module.getIdentifier().toString())
                .toList();
    }

    /**
     * 모듈의 {@code package-info.java}에 선언한 쓸 수 있는 모듈을 읽는다.
     *
     * @param module 모듈 이름
     * @return 선언한 값. 표기 차이를 없애려고 공백을 지운다
     */
    private static Set<String> declaredDependencies(String module) {
        Package modulePackage = packageInfoOf(module).getPackage();
        var declaration = modulePackage.getAnnotation(org.springframework.modulith.ApplicationModule.class);

        assertThat(declaration)
                .as("%s 모듈의 package-info.java에 @ApplicationModule 선언이 있어야 한다", module)
                .isNotNull();

        Set<String> declared = new TreeSet<>();
        Arrays.stream(declaration.allowedDependencies())
                .map(dependency -> dependency.replace(" ", ""))
                .forEach(declared::add);
        return declared;
    }

    /**
     * 모듈의 {@code package-info} 클래스를 불러온다.
     *
     * @param module 모듈 이름
     * @return 컴파일된 {@code package-info} 클래스
     */
    private static Class<?> packageInfoOf(String module) {
        String className = BatonBackApplication.class.getPackageName() + "." + module + ".package-info";
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException exception) {
            throw new AssertionError(module + " 모듈에 @ApplicationModule을 선언한 package-info.java가 없다", exception);
        }
    }

    /**
     * 아키텍처 문서의 표에 따라 모듈이 선언해야 하는 값을 만든다.
     *
     * <p>다른 기능 모듈은 {@code api} 패키지만 쓸 수 있으므로 {@code 모듈::api}로 적는다.
     * 공통 모듈은 {@code api} 패키지를 따로 두지 않으므로 이름만 적는다.
     * 공통 모듈 자신은 표에 적힌 모듈만 쓴다.
     *
     * <p>표에는 있지만 아직 코드가 없는 모듈은 뺀다. Spring Modulith가 없는 모듈 이름을 적은 선언을
     * 잘못된 선언으로 거절하기 때문이다. 그 모듈의 코드가 생기면 이 값에 다시 들어가므로,
     * 그때 선언에 추가하지 않으면 이 검사가 실패한다.
     *
     * @param module 모듈 이름
     * @return 선언해야 하는 값
     */
    private static Set<String> expectedDependencies(String module) {
        Set<String> expected = new TreeSet<>();
        List<String> existingModules = moduleNames();
        USABLE_MODULES.get(module).stream()
                .filter(existingModules::contains)
                .forEach(usable -> expected.add(COMMON_MODULES.contains(usable) ? usable : usable + "::api"));
        if (!COMMON_MODULES.contains(module)) {
            expected.addAll(COMMON_MODULES);
        }
        return expected;
    }
}
