/**
 * 메일 발송, Redis, 설정 같은 기술 기반을 두는 모듈이다.
 *
 * <p>다른 모듈을 쓰지 않는다. 쓸 수 있는 모듈의 선언은 {@code docs/architecture.md} 2장의 표와
 * 같아야 하며, 테스트 {@code ModuleBoundaryTests}가 이를 검사한다.
 */
@ApplicationModule(allowedDependencies = {})
package baton.batonback.platform;

import org.springframework.modulith.ApplicationModule;
