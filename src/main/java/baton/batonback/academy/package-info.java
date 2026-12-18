/** 학원별 등록과 검수 신청, 운영자 심사를 관리한다. */
@ApplicationModule(allowedDependencies = {"shared", "platform", "account::api", "region::api", "audit::api", "notification::api"})
package baton.batonback.academy;

import org.springframework.modulith.ApplicationModule;
