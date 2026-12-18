package baton.batonback.account.api;

import java.util.UUID;

/** 다른 모듈이 이메일 주소를 직접 가져가지 않고 발송 대상인지 확인한다. */
public interface AccountContact {

    /** 인증된 주소가 있는 활성 계정만 필수 안내를 받을 수 있다. */
    boolean canReceiveNotice(UUID id);
}
