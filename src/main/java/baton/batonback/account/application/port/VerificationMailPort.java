package baton.batonback.account.application.port;

/**
 * 인증 메일을 보내 달라고 요청하는 창구다. 실제로 메일을 보내는 방법은 이 모듈이 알지 못한다.
 */
public interface VerificationMailPort {

    /**
     * 이메일 소유 확인 메일을 보내 달라고 요청한다.
     *
     * <p>DB 트랜잭션이 커밋된 뒤에만 부른다. 실패해도 가입 결과를 되돌리지 않는다.
     *
     * @param mail 받는 사람과 인증 링크에 넣을 값
     */
    void sendEmailVerification(EmailVerificationMail mail);
}
