/**
 * 회원, 로그인 수단, 일회성 인증, 약관 동의를 맡는 모듈이다.
 *
 * <p>테이블 {@code account}, {@code auth_identity}, {@code auth_challenge}, {@code terms_acceptance}를 가진다.
 * 쓸 수 있는 모듈의 선언은 {@code docs/architecture.md} 2장의 표와 같아야 하며,
 * 테스트 {@code ModuleBoundaryTests}가 이를 검사한다.
 *
 * <p>표에 따르면 기능 모듈 가운데 {@code audit}를 쓸 수 있다. {@code audit} 모듈의 코드가 아직 없어
 * 지금은 적지 않는다. 없는 모듈 이름을 적으면 Spring Modulith가 선언을 거절한다.
 * {@code audit} 모듈을 만들 때 {@code "audit::api"}를 추가한다.
 */
@ApplicationModule(allowedDependencies = {"shared", "platform"})
package baton.batonback.account;

import org.springframework.modulith.ApplicationModule;
