package baton.batonback.account.application.command;

import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.account.SocialIdentity;
import baton.batonback.account.domain.terms.TermsAcceptance;
import baton.batonback.account.domain.terms.TermsAcceptanceRepository;
import baton.batonback.account.domain.terms.TermsType;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 소셜 회원과 로그인 수단, 약관을 함께 저장하는 DB 작업만 담당한다. */
@Service
@RequiredArgsConstructor
class SocialRegistration {

    private final AccountRepository accounts;
    private final TermsAcceptanceRepository acceptances;
    private final Clock clock;

    /** 서로 다른 가입 요청이 동일 신원으로 경합하면 고유 제약에서 한 트랜잭션만 성공한다. */
    @Transactional
    public void register(SocialIdentity identity, AccountRole role, List<TermsType> terms) {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var account = Account.signUpWithSocial(UUID.randomUUID(), UUID.randomUUID(), role, identity, now);
        accounts.add(account);
        acceptances.addAll(terms.stream()
                .map(type -> TermsAcceptance.ofCurrentVersion(UUID.randomUUID(), account.id(), type, now))
                .toList());
    }
}
