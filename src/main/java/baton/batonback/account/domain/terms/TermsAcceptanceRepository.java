package baton.batonback.account.domain.terms;

import java.util.List;

/**
 * 약관 동의 기록을 저장하는 저장소다. 구현은 {@code infrastructure/persistence}에 둔다.
 */
public interface TermsAcceptanceRepository {

    /**
     * 약관 동의 기록을 저장한다.
     *
     * @param acceptances 새 동의 기록
     */
    void addAll(List<TermsAcceptance> acceptances);
}
