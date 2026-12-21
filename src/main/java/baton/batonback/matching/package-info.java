/** 원장과 강사의 익명 조건 대조 및 매칭 규칙을 관리한다. */
@ApplicationModule(allowedDependencies = {"shared", "platform", "job::api", "instructor::api",
        "academy::api", "account::api", "safety::api", "notification::api", "audit::api", "region::api"})
package baton.batonback.matching;

import org.springframework.modulith.ApplicationModule;
