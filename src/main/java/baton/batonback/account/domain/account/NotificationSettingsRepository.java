package baton.batonback.account.domain.account;

import java.time.Instant;
import java.util.UUID;

/** 계정의 다른 속성과 분리해 이메일 알림 선택만 읽고 변경한다. */
public interface NotificationSettingsRepository {

    /** 화면용 설정과 회원 버전만 조회한다. */
    NotificationSettings get(UUID member);

    /** 변경할 회원을 영속성 컨텍스트에 올리고 현재 선택과 버전을 반환한다. */
    NotificationSettings forChange(UUID member);

    /** 동일 트랜잭션에서 변경 내용을 반영하고 갱신된 버전을 반환한다. */
    NotificationSettings save(UUID member, NotificationSettings requested, Instant at);
}
