package baton.batonback.account.application.command;

import baton.batonback.account.application.port.AccessTokens;
import baton.batonback.account.domain.account.Account;
import baton.batonback.account.domain.account.AccountRepository;
import baton.batonback.account.domain.account.AuthProvider;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 제공자 통신은 탈퇴 트랜잭션 밖에서만 수행한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SocialWithdrawalService {

    private final AccountRepository accounts;
    private final SocialLoginService social;
    private final AccountWithdrawal withdrawal;

    /** 로그인한 회원의 제공자를 선택한다. 다른 회원이나 제공자는 요청에서 받지 않는다. */
    @Transactional(readOnly = true)
    public SocialLoginService.Start start(CurrentUser user, String access) {
        var claims = withdrawal.claimsFor(user, access);
        var account = accounts.findSocialMember(user.id()).filter(Account::isActiveSocialMember)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.AUTH_FORBIDDEN));
        return social.startWithdrawal(account.identity().provider(), binding(claims));
    }

    /** 콜백을 마친 브라우저의 최종 확인 후에만 코드를 교환하고 본인 탈퇴를 커밋한다. */
    @Transactional(propagation = Propagation.NEVER)
    public Result confirm(CurrentUser user, String access, String ticket, boolean confirmed) {
        if (!confirmed) throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        var claims = withdrawal.claimsFor(user, access);
        var verified = social.reauthenticate(binding(claims), ticket);
        withdrawal.withdrawSocial(user, claims, verified.identity());

        // DB 커밋이 끝났다. 외부 장애 때문에 이미 종료한 매칭이나 로그인 권한을 복구하지 않는다.
        var provider = verified.identity().provider();
        try {
            verified.disconnect().run();
            return new Result(provider, true);
        } catch (RuntimeException unavailable) {
            log.warn("탈퇴는 완료했지만 소셜 연결 해제를 확인하지 못했습니다. 제공자={}", provider);
            return new Result(provider, false);
        }
    }

    /** 토큰을 갱신해도 동일 기기라면 유효하다. 재로그인하거나 기기가 바뀌면 다른 값이 된다. */
    private String binding(AccessTokens.Claims claims) {
        return TokenSecrets.digest(claims.accountId() + "." + claims.sid());
    }

    /** 탈퇴는 완료됐다. 해제 확인 실패 시 화면에서 해당 제공자의 수동 해제를 안내한다. */
    public record Result(AuthProvider provider, boolean disconnected) {}
}
