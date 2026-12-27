package baton.batonback.account.application.command;

import baton.batonback.account.domain.AccountErrorCode;
import baton.batonback.account.domain.account.AccountRole;
import baton.batonback.account.domain.terms.SignUpTermsPolicy;
import baton.batonback.account.domain.terms.TermsSelection;
import baton.batonback.shared.BusinessException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 가입을 먼저 커밋하고, 회원 상태를 다시 확인해 자동 로그인한다. */
@Service
@RequiredArgsConstructor
public class SocialSignUpService {

    private final SignUpGate signUps;
    private final SocialLoginService social;
    private final SocialRegistration registration;
    private final SocialMemberLogin members;

    /** 외부 트랜잭션에 묶여 가입 커밋 전에 Redis 로그인 기록이 만들어지는 것을 방지한다. */
    @Transactional(propagation = Propagation.NEVER)
    public LoginService.Grant signUp(String ticket, String role, List<TermsSelection> agreedTerms) {
        signUps.requireOpen();
        // 사용자가 바로잡을 수 있는 오류는 일회용 가입 정보를 소비하기 전에 알려준다.
        var violations = new FieldViolations();
        var selectedRole = violations.collect("role", () -> AccountRole.forSignUp(role));
        var terms = violations.collect("agreedTerms", () -> SignUpTermsPolicy.check(agreedTerms));
        violations.throwIfAny();
        try {
            var pending = social.claimSignUp(ticket);
            registration.register(pending.identity(), selectedRole, terms);
            // 여기서부터 실패해도 이미 생성된 회원은 유지된다. 다음 인증에서는 기존 회원을 찾는다.
            return members.login(pending.identity(), pending.rememberMe())
                    .orElseThrow(() -> new BusinessException(AccountErrorCode.AUTH_SOCIAL_INVALID));
        } catch (DataAccessException unavailable) {
            throw new BusinessException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
