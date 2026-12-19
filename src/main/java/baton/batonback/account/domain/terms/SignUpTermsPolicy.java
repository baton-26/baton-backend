package baton.batonback.account.domain.terms;

import baton.batonback.account.domain.InvalidValueException;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 가입할 때 받은 약관 동의가 유효한지 검사하는 규칙이다.
 *
 * <p>가입자가 본 버전과 서버가 지금 동의를 받는 버전이 다르면 받지 않는다.
 * 보지 않은 버전에 동의한 것으로 기록되면 안 되기 때문이다.
 */
public final class SignUpTermsPolicy {

    /** 인스턴스를 만들지 않는 규칙 클래스다. */
    private SignUpTermsPolicy() {
    }

    /**
     * 가입자가 보낸 약관 동의를 검사하고, 동의한 약관의 종류를 돌려준다.
     *
     * @param selections 가입자가 동의했다고 보낸 약관 목록
     * @return 동의한 약관의 종류. 약관을 정의한 순서대로 정렬돼 있다
     * @throws InvalidValueException 모르는 약관, 지금과 다른 버전, 같은 약관의 중복, 필수 약관 누락이 있을 때
     */
    public static List<TermsType> check(List<TermsSelection> selections) {
        if (selections == null) {
            throw missingRequired();
        }
        Set<TermsType> agreed = EnumSet.noneOf(TermsType.class);
        for (TermsSelection selection : selections) {
            TermsType type = typeOf(selection);
            if (!type.currentVersion().equals(selection.version())) {
                throw new InvalidValueException("OUTDATED_VERSION", "약관이 바뀌었습니다. 새로 고친 뒤 다시 동의해 주세요.");
            }
            if (!agreed.add(type)) {
                throw new InvalidValueException("DUPLICATE", "같은 약관이 두 번 들어 있습니다.");
            }
        }
        for (TermsType type : TermsType.values()) {
            if (type.isRequired() && !agreed.contains(type)) {
                throw missingRequired();
            }
        }
        // EnumSet은 약관을 정의한 순서대로 돌려준다.
        return new ArrayList<>(agreed);
    }

    /**
     * 동의 한 건의 약관 종류 코드를 약관 종류로 바꾼다.
     *
     * @param selection 가입자가 보낸 동의 한 건
     * @return 약관 종류
     * @throws InvalidValueException 모르는 약관 종류일 때
     */
    private static TermsType typeOf(TermsSelection selection) {
        if (selection != null) {
            for (TermsType type : TermsType.values()) {
                if (type.name().equals(selection.type())) {
                    return type;
                }
            }
        }
        throw new InvalidValueException("UNKNOWN_TYPE", "알 수 없는 약관입니다.");
    }

    /**
     * 필수 약관 누락을 알리는 예외를 만든다.
     *
     * @return 필수 약관 누락 오류
     */
    private static InvalidValueException missingRequired() {
        return new InvalidValueException("REQUIRED", "필수 약관에 모두 동의해야 가입할 수 있습니다.");
    }
}
