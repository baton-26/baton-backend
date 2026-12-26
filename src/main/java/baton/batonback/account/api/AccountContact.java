package baton.batonback.account.api;

import java.util.UUID;

/** 다른 모듈이 이메일 주소를 직접 가져가지 않고 발송 대상인지 확인한다. */
public interface AccountContact {

    /** 인증된 주소가 있는 활성 계정만 필수 안내를 받을 수 있다. */
    boolean canReceiveNotice(UUID id);

    /** 새 추천과 이메일 알림을 모두 허용하고 이메일 인증을 마친 회원인지 확인한다. */
    boolean canReceiveRecommendation(UUID id);

    /** 면접 변경 안내를 이메일로 보낼 수 있는지 확인한다. */
    boolean canReceiveInterviewChange(UUID id);
}
