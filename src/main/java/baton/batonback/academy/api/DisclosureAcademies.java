package baton.batonback.academy.api;

import baton.batonback.platform.CurrentUser;
import java.util.UUID;

/** 공개 동의 과정에서 학원명·연락처 원문과 정보 버전의 조회 범위를 구분한다. */
public interface DisclosureAcademies {

    /** 승인과 소유권을 고정하고 원문 없이 공개 항목의 입력 여부도 확인한다. */
    Version lockVersion(UUID owner, UUID academy);

    /** 면접 장소가 따로 지정된 경우 학원 기본 주소는 필수가 아니다. */
    record Version(int value, boolean contactComplete, boolean hasAddress) {}

    /** 원장이 본인의 학원 정보를 미리 확인한다. */
    Details own(CurrentUser user, UUID academy);

    /** 양측 동의가 확인된 면접에서만 해당 학원의 공개 정보를 받는다. */
    Details disclosed(UUID owner, UUID academy, int expectedVersion);

    /** 공개할 담당자 연락처는 학원 정보에서 가져온다. */
    record Details(String name, String contact, String address) {

        /** 학원 정보가 로그에 기록되지 않게 한다. */
        @Override
        public String toString() {
            return "Details[가림]";
        }
    }
}
