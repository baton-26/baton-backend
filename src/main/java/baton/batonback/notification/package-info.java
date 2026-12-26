/** 업무와 같은 트랜잭션에서 알림과 발송 대기를 생성한다. */
@ApplicationModule(allowedDependencies = {"shared", "platform", "account::api", "audit::api"})
package baton.batonback.notification;

import org.springframework.modulith.ApplicationModule;
