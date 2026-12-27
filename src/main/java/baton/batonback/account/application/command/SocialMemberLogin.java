package baton.batonback.account.application.command;

import baton.batonback.account.application.port.LoginStore.Mode;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.SocialIdentity;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 외부 인증을 끝낸 뒤에만 회원 조회와 토큰 발급용 DB 트랜잭션을 연다. */
@Service
@RequiredArgsConstructor
class SocialMemberLogin {

    private final AccountRepository accounts;
    private final LoginService logins;

    /** 미등록인 경우에만 빈 결과를 준다. 정지·탈퇴·버전 변경에 따른 거절은 그대로 전파한다. */
    @Transactional
    public Optional<LoginService.Grant> login(SocialIdentity identity, boolean rememberMe) {
        Mode mode = rememberMe ? Mode.REMEMBERED : Mode.SESSION;
        return accounts.lockBySocialIdentity(identity).map(account -> logins.start(account, mode));
    }
}
