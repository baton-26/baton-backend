package baton.batonback.account.application.command;

import baton.batonback.account.domain.InvalidValueException;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.FieldViolation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 도메인 규칙에 맞지 않는 입력값을 입력란별로 모은다.
 *
 * <p>첫 오류에서 멈추지 않고 끝까지 검사해, 화면이 고칠 곳을 한 번에 알 수 있게 한다.
 * 도메인은 입력란 이름을 모르므로 여기에서 이름을 붙인다.
 */
final class FieldViolations {

    private final List<FieldViolation> violations = new ArrayList<>();

    /**
     * 값을 만드는 규칙을 실행한다. 규칙에 맞지 않으면 오류를 기록하고 {@code null}을 돌려준다.
     *
     * @param field 요청의 입력란 이름
     * @param rule 값을 검사하고 만들어 내는 도메인 규칙
     * @param <T> 만들어 낼 값의 타입
     * @return 규칙을 통과한 값. 통과하지 못했으면 {@code null}
     */
    <T> T collect(String field, Supplier<T> rule) {
        try {
            return rule.get();
        } catch (InvalidValueException exception) {
            violations.add(new FieldViolation(field, exception.code(), exception.getMessage()));
            return null;
        }
    }

    /**
     * 값을 만들지 않고 검사만 하는 규칙을 실행한다. 규칙에 맞지 않으면 오류를 기록한다.
     *
     * @param field 요청의 입력란 이름
     * @param rule 값을 검사하는 도메인 규칙
     */
    void check(String field, Runnable rule) {
        collect(field, () -> {
            rule.run();
            return null;
        });
    }

    /**
     * 기록한 오류가 하나라도 있으면 400 응답이 되는 예외를 던진다.
     *
     * @throws BusinessException 입력란 오류가 있을 때 ({@code REQUEST_INVALID})
     */
    void throwIfAny() {
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID, violations);
        }
    }
}
