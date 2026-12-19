/** 강사 본인의 프로필과 희망 조건, 제외할 학원만 관리한다. */
@ApplicationModule(allowedDependencies = {"shared", "platform", "account::api", "region::api"})
package baton.batonback.instructor;

import org.springframework.modulith.ApplicationModule;
