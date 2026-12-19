package baton.batonback.account.web;

import baton.batonback.account.application.command.EmailSignUpCommand;
import baton.batonback.account.domain.terms.TermsSelection;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 이메일 가입 요청의 본문이다.
 *
 * <p>여기에서는 값이 들어 있는지만 본다. 이메일 형식, 비밀번호 길이, 역할, 약관 규칙은 도메인이 검사한다.
 *
 * @param email 로그인에 쓸 이메일
 * @param password 비밀번호. 8자 이상
 * @param role 역할 코드. {@code OWNER}(원장) 또는 {@code INSTRUCTOR}(강사)
 * @param agreedTerms 동의한 약관 목록. 필수 약관을 모두 담아야 한다
 */
record SignUpRequest(
        @NotBlank(message = "이메일을 입력해 주세요.") String email,
        @NotNull(message = "비밀번호를 입력해 주세요.") String password,
        @NotBlank(message = "역할을 선택해 주세요.") String role,
        @NotNull(message = "약관 동의가 필요합니다.") List<@NotNull(message = "약관 항목이 비어 있습니다.") @Valid Terms> agreedTerms) {

    /**
     * 동의한 약관 한 건이다.
     *
     * @param type 약관 종류 코드. {@code SERVICE_TERMS}, {@code PRIVACY_POLICY}, {@code MARKETING_EMAIL}
     * @param version 화면에서 본 약관의 버전. 예: {@code 0.1}
     */
    record Terms(
            @NotBlank(message = "약관 종류가 필요합니다.") String type,
            @NotBlank(message = "약관 버전이 필요합니다.") String version) {
    }

    /**
     * 가입 처리에 넘길 요청으로 옮긴다.
     *
     * @return 가입 요청
     */
    EmailSignUpCommand toCommand() {
        List<TermsSelection> selections = agreedTerms.stream()
                .map(terms -> new TermsSelection(terms.type(), terms.version()))
                .toList();
        return new EmailSignUpCommand(email, password, role, selections);
    }

    /**
     * 로그에 이메일과 비밀번호가 찍히지 않도록 값을 가린다.
     *
     * @return 입력값을 담지 않은 문자열
     */
    @Override
    public String toString() {
        return "SignUpRequest[가림]";
    }
}
