/**
 * 회원, 로그인 수단, 일회성 인증, 약관 동의를 맡는 모듈이다.
 *
 * <p>테이블 {@code account}, {@code auth_identity}, {@code auth_challenge}, {@code terms_acceptance}를 가진다.
 * 쓸 수 있는 모듈의 선언은 {@code docs/architecture.md} 2장의 표와 같아야 하며,
 * 테스트 {@code ModuleBoundaryTests}가 이를 검사한다.
 *
 * <p>운영자의 열람 기록은 감사 모듈의 공개 기능으로만 남길 수 있다.
 */
@ApplicationModule(allowedDependencies = {"shared", "platform", "audit::api"})
package baton.batonback.account;

import org.springframework.modulith.ApplicationModule;
