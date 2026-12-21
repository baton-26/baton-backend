/** 차단·제재 원본은 이 모듈 안에 두고 연결을 제한할 대상만 알려 준다. */
@ApplicationModule(allowedDependencies = {"shared", "platform", "account::api", "audit::api", "notification::api"})
package baton.batonback.safety;

import org.springframework.modulith.ApplicationModule;
