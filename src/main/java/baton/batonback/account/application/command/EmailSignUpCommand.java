package baton.batonback.account.application.command;

import baton.batonback.account.domain.terms.TermsSelection;

import java.util.List;

/**
 * 이메일 가입 요청 한 건이다. 화면에서 받은 값을 검사하기 전 그대로 담는다.
 *
 * @param email 로그인에 쓸 이메일
 * @param password 비밀번호 원문. 해시로 바꾼 뒤에는 어디에도 남기지 않는다
 * @param role 역할 코드. {@code OWNER} 또는 {@code INSTRUCTOR}
 * @param agreedTerms 동의한 약관 목록
 */
public record EmailSignUpCommand(String email, String password, String role, List<TermsSelection> agreedTerms) {

    /**
     * 로그에 이메일과 비밀번호가 찍히지 않도록 값을 가린다.
     *
     * @return 입력값을 담지 않은 문자열
     */
    @Override
    public String toString() {
        return "EmailSignUpCommand[가림]";
    }
}
