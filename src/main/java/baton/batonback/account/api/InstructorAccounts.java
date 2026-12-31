package baton.batonback.account.api;

import java.util.UUID;

/** 강사 역할과 활성 상태만 조회하는 내부 기능이다. */
public interface InstructorAccounts {

    /** 신규 개인정보를 저장하기 전에 탈퇴와 순서를 정한다. */
    boolean lockActive(UUID id);

    /** 구직 시작과 추천 직전에 계정 상태를 확인한다. */
    boolean active(UUID id);
}
