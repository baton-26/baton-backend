package baton.batonback.account.application.command;

import baton.batonback.account.api.InstructorContactChanged;
import baton.batonback.account.domain.account.InstructorContact;
import baton.batonback.account.domain.account.InstructorContacts;
import baton.batonback.platform.CurrentUser;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 본인 연락처를 저장해도 면접 상대에 대한 동의는 생성하지 않는다. */
@Service
@RequiredArgsConstructor
public class InstructorContactService {

    private final InstructorContacts contacts;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 가입 직후에는 이름과 연락처가 모두 비어 있을 수 있다. */
    @Transactional(readOnly = true)
    public InstructorContact get(CurrentUser user) {
        return contacts.get(user.require("INSTRUCTOR"));
    }

    /** 값이 달라진 경우에만 버전을 올리고 같은 트랜잭션에서 이전 동의를 종료한다. */
    @Transactional
    public InstructorContact change(CurrentUser user, int version, String name, String phone) {
        var id = user.require("INSTRUCTOR");
        var before = contacts.get(id);
        var next = before.change(version, name, phone);
        if (!next.equals(before)) {
            contacts.update(id, next, clock.instant());
            events.publishEvent(new InstructorContactChanged(id));
        }
        return next;
    }
}
