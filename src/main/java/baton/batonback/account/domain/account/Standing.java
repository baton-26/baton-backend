package baton.batonback.account.domain.account;

import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;

/** 이용 상태 전환에는 회원의 비밀번호와 연락처가 필요하지 않다. */
public record Standing(UUID id, AccountRole role, AccountStatus status) {

    /** 탈퇴는 제재나 제재 종료로 되돌릴 수 없다. */
    public boolean withdrawn() {
        return status == AccountStatus.WITHDRAWN;
    }

    /** 이미 탈퇴했거나 직전에 이용 정지된 계정은 새 탈퇴로 다시 기록하지 않는다. */
    public Standing withdraw() {
        if (status != AccountStatus.ACTIVE) throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        return new Standing(id, role, AccountStatus.WITHDRAWN);
    }

    /** 중복 정지는 개별 제재 기록에 남기고 동일한 상태 전환을 반복하지 않는다. */
    public Standing suspend() {
        return status == AccountStatus.ACTIVE ? new Standing(id, role, AccountStatus.SUSPENDED) : this;
    }

    /** 정지가 모두 끝났어도 현재 정지된 회원만 복원한다. */
    public Standing resume(boolean completed) {
        return status == AccountStatus.SUSPENDED && completed ? new Standing(id, role, AccountStatus.ACTIVE) : this;
    }
}
