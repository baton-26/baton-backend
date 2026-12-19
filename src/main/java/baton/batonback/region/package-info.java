/**
 * 학원 소재지, 강사 희망 지역, 공고 근무 지역이 함께 쓰는 지역 코드를 맡는 모듈이다.
 *
 * <p>지역은 Flyway 스크립트로만 넣는 기준 데이터이며 이 모듈은 읽기만 한다.
 * 다른 기능 모듈을 쓰지 않는다. 쓸 수 있는 모듈의 선언은 {@code docs/architecture.md} 2장의 표와
 * 같아야 하며, 테스트 {@code ModuleBoundaryTests}가 이를 검사한다.
 */
@ApplicationModule(allowedDependencies = {"shared", "platform"})
package baton.batonback.region;

import org.springframework.modulith.ApplicationModule;
