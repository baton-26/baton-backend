package baton.batonback.instructor.domain;

import baton.batonback.shared.AcademyKeys;
import java.time.Instant;
import java.util.UUID;

/** 학원 회원 데이터에 연결하지 않고 강사 본인이 입력한 기준만 보관한다. */
public record ExcludedAcademy(UUID id, String academyName, String regionId, String phone, Instant createdAt) {

    /** 전화번호는 선택 사항이다. 시군구 소속 여부는 지역 모듈에서 확인한다. */
    public ExcludedAcademy {
        ProfileChecks.require(academyName != null && academyName.length() <= 120
                && !AcademyKeys.name(academyName).isBlank(), "academyName");
        ProfileChecks.require(regionId != null && regionId.matches("[0-9]{10}"), "regionId");
        phone = phone == null || phone.isBlank() ? null : phone.strip();
        ProfileChecks.require(phone == null || phone.length() <= 30 && phone.matches("[0-9 ()-]+")
                && AcademyKeys.phone(phone).matches("[0-9]{8,11}"), "phone");
    }

    /** 본인 목록의 원문은 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ExcludedAcademy[가림]";
    }
}
