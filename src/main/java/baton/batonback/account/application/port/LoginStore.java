package baton.batonback.account.application.port;

import java.util.UUID;

/** 기기별 로그인 수명과 연속 실패 제한을 저장한다. */
public interface LoginStore {

    /** 다섯 번 연속 실패한 주소를 차단한다. */
    void checkUnlocked(String email);

    /** 로그인 실패 횟수를 올린다. */
    void fail(String email);

    /** 로그인에 성공한 이메일의 실패 기록을 지운다. */
    void clearFailures(String email);

    /** 기기별 기록을 절대 만료와 미사용 한도 중 더 짧은 기간 동안 저장한다. */
    void start(UUID sid, Device device, String digest);

    /** 만료를 연장하지 않고 현재 기기의 상태만 조회한다. */
    Device find(UUID sid);

    /** 현재 해시가 일치할 때만 교체하고 직전 값 재사용은 유예 규칙에 따라 처리한다. */
    boolean rotate(UUID sid, String current, String next, long seconds);

    /** 해당 로그인 한 건만 삭제한다. */
    void end(UUID sid);

    /** 회원 탈퇴 후 다른 기기에서 발급된 기록까지 제거한다. */
    void endAll(UUID member);

    /** 토큰 원문을 저장하지 않는 기기 정보다. */
    record Device(UUID accountId, int version, Mode mode, long deadline) {}

    /** 미사용 한도와 최초 로그인부터의 최대 유지 일수를 구분한다. */
    enum Mode {
        SESSION(1, 1), REMEMBERED(14, 30), APP(30, 90);

        public final int idleDays;
        public final int totalDays;

        /** 두 종류의 만료를 별도로 보관한다. */
        Mode(int idleDays, int totalDays) {
            this.idleDays = idleDays;
            this.totalDays = totalDays;
        }
    }
}
