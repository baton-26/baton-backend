package baton.batonback.account.api;

import baton.batonback.platform.CurrentUser;
import java.util.UUID;

/** 면접에서 정보 버전과 허용된 강사 연락처만 제공한다. */
public interface DisclosureAccounts {

    /** 동의를 기록할 때까지 계정 변경과 경합하지 않도록 순서대로 공유 잠금을 얻는다. */
    Versions lockVersions(UUID owner, UUID instructor);

    /** 로그인한 강사 자신이 제출한 값만 읽는다. */
    Personal own(CurrentUser user);

    /** 양측의 버전과 강사 공개 항목의 입력 여부다. 원문과 내부 버전은 화면에 전송하지 않는다. */
    record Versions(int owner, int instructor, boolean instructorComplete) {}

    /** 매칭에서 양측 동의를 검증한 뒤 같은 트랜잭션에서만 호출한다. */
    Personal disclosed(UUID instructor, int expectedVersion);

    /** 강사의 공개 항목만 담는다. */
    record Personal(String name, String phone) {

        /** 원문을 출력하지 않는다. */
        @Override
        public String toString() {
            return "Personal[가림]";
        }
    }
}
