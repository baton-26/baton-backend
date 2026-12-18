package baton.batonback.account.domain.terms;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 회원이 약관 한 종류의 한 버전에 동의했다는 기록이다. 쌓기만 하고 내용을 고치지 않는다.
 *
 * @param id 약관 동의 ID
 * @param accountId 동의한 회원 ID
 * @param type 약관 종류
 * @param version 동의한 약관의 버전
 * @param agreedAt 동의 시각
 */
public record TermsAcceptance(UUID id, UUID accountId, TermsType type, String version, Instant agreedAt) {

    /**
     * 빠진 값이 없는지 확인한다.
     *
     * @param id 약관 동의 ID
     * @param accountId 동의한 회원 ID
     * @param type 약관 종류
     * @param version 동의한 약관의 버전
     * @param agreedAt 동의 시각
     */
    public TermsAcceptance {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(agreedAt, "agreedAt");
    }

    /**
     * 지금 동의를 받는 버전에 대한 동의 기록을 만든다.
     *
     * @param id 새 약관 동의 ID
     * @param accountId 동의한 회원 ID
     * @param type 약관 종류
     * @param now 동의 시각
     * @return 현재 버전에 대한 동의 기록
     */
    public static TermsAcceptance ofCurrentVersion(UUID id, UUID accountId, TermsType type, Instant now) {
        return new TermsAcceptance(id, accountId, type, type.currentVersion(), now);
    }
}
