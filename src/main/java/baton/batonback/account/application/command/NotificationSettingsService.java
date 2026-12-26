package baton.batonback.account.application.command;

import baton.batonback.account.domain.account.NotificationSettings;
import baton.batonback.account.domain.account.NotificationSettingsRepository;
import baton.batonback.platform.CurrentUser;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 로그인한 회원 자신의 이메일 알림 설정을 다룬다. */
@Service
@RequiredArgsConstructor
public class NotificationSettingsService {

    private final NotificationSettingsRepository repository;
    private final Clock clock;

    /** 주소나 연락처를 읽지 않고 현재 설정을 확인한다. */
    @Transactional(readOnly = true)
    public NotificationSettings get(CurrentUser user) {
        return repository.get(user.id());
    }

    /** 회원이 확인한 버전을 먼저 검사한다. 그 이후의 동시 변경은 JPA 낙관적 잠금으로 막는다. */
    @Transactional
    public NotificationSettings change(CurrentUser user, NotificationSettings requested) {
        var current = repository.forChange(user.id());
        if (!current.requiresUpdate(requested)) return current;
        return repository.save(user.id(), requested, clock.instant());
    }
}
