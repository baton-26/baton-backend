package baton.batonback.account.api;

import baton.batonback.platform.CurrentUser;
import java.util.UUID;

/** 면접 동의에 필요한 양측의 버전과 본인 미리보기만 제공한다. */
public interface DisclosureAccounts {

    /** 동의를 기록할 때까지 계정 변경과 경합하지 않도록 순서대로 공유 잠금을 얻는다. */
    Versions lockVersions(UUID owner, UUID instructor);

    /** 로그인한 강사 자신이 제출한 값만 읽는다. */
    Personal own(CurrentUser user);

    /** 양측의 정보 버전이다. 상대방 버전은 화면에 전송하지 않는다. */
    record Versions(int owner, int instructor) {}

    /** 본인 미리보기 전용 정보다. */
    record Personal(String name, String phone) {

        /** 원문을 출력하지 않는다. */
        @Override
        public String toString() {
            return "Personal[가림]";
        }
    }
}
