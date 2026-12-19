package baton.batonback.account.domain.terms;

/**
 * 가입자가 "동의했다"고 보낸 약관 한 건이다. 아직 검사하지 않은 값이다.
 *
 * @param type 약관 종류 코드. 예: {@code SERVICE_TERMS}
 * @param version 가입자가 화면에서 본 약관의 버전
 */
public record TermsSelection(String type, String version) {
}
