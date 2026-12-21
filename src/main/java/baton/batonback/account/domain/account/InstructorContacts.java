package baton.batonback.account.domain.account;

import java.time.Instant;
import java.util.UUID;

/** 활성 강사 본인의 정보만 다루며 비밀번호 변경과 분리한다. */
public interface InstructorContacts {

    /** 현재 회원의 이름·연락처와 정보 버전만 읽는다. */
    InstructorContact get(UUID account);

    /** JPA 잠금 버전을 검증하고 동의 종료 전에 변경을 반영한다. */
    void update(UUID account, InstructorContact contact, Instant now);
}
