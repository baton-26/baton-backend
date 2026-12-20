package baton.batonback.account.web;

import baton.batonback.account.application.command.EmailSignUpResult;
import baton.batonback.account.application.command.EmailSignUpService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 회원을 만드는 API다.
 *
 * <p>가입은 로그인하기 전에 쓰는 기능이므로 보안 설정에서 이 주소의 POST만 로그인 없이 열어 둔다.
 */
@RestController
@RequestMapping("/api/v1/accounts")
class AccountController {

    private final EmailSignUpService emailSignUpService;

    /**
     * @param emailSignUpService 이메일 가입 처리
     */
    AccountController(EmailSignUpService emailSignUpService) {
        this.emailSignUpService = emailSignUpService;
    }

    /**
     * 이메일과 비밀번호로 가입한다.
     *
     * <p>성공하면 이메일 미인증 상태의 회원이 만들어지고 인증 메일 발송을 요청한다.
     * 낼 수 있는 오류: {@code REQUEST_INVALID}(400, 입력란별 오류 포함),
     * {@code ACCOUNT_SIGNUP_DISABLED}(403), {@code ACCOUNT_EMAIL_ALREADY_REGISTERED}(409).
     *
     * @param request 가입 요청 본문
     * @return 새로 만든 회원의 ID
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    SignUpResponse signUp(@Valid @RequestBody SignUpRequest request) {
        EmailSignUpResult result = emailSignUpService.signUp(request.toCommand());
        return new SignUpResponse(result.accountId());
    }
}
