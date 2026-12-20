/** 원장 소유의 구인 공고와 공고별 수업 조건을 관리한다. */
@ApplicationModule(allowedDependencies = {"shared", "platform", "academy::api", "region::api", "notification::api", "audit::api"})
package baton.batonback.job;

import org.springframework.modulith.ApplicationModule;
