package baton.batonback.account.domain.terms;

/**
 * 가입할 때 동의를 받는 약관의 종류다. 이름이 {@code terms_acceptance.terms_type}에 저장된다.
 *
 * <p>약관 본문은 화면에 있고, 본문을 바꾸면 여기의 현재 버전도 함께 올린다.
 */
public enum TermsType {

    /** 서비스 이용약관. 동의해야 가입할 수 있다. */
    SERVICE_TERMS(true, "0.1"),

    /** 개인정보 처리방침. 동의해야 가입할 수 있다. */
    PRIVACY_POLICY(true, "0.1"),

    /** 바톤 소식과 제안을 이메일로 받는 데 대한 동의. 동의하지 않아도 가입할 수 있다. */
    MARKETING_EMAIL(false, "0.1");

    /** 가입하려면 반드시 동의해야 하는지 여부 */
    private final boolean required;

    /** 지금 동의를 받는 버전 */
    private final String currentVersion;

    /**
     * @param required 반드시 동의해야 하면 {@code true}
     * @param currentVersion 지금 동의를 받는 버전
     */
    TermsType(boolean required, String currentVersion) {
        this.required = required;
        this.currentVersion = currentVersion;
    }

    /**
     * 가입하려면 반드시 동의해야 하는 약관인지 알려 준다.
     *
     * @return 필수 약관이면 {@code true}
     */
    public boolean isRequired() {
        return required;
    }

    /**
     * 지금 동의를 받는 버전을 반환한다.
     *
     * @return 버전 표기. 예: {@code 0.1}
     */
    public String currentVersion() {
        return currentVersion;
    }
}
