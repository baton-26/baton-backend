package baton.batonback.academy.domain;

import baton.batonback.shared.AcademyKeys;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.time.LocalDate;
import java.util.Objects;
import java.util.stream.Stream;

/** 신청 당시의 값과 현재 값을 독립적으로 보관하기 위한 불변 자료다. */
public record AcademyDetails(String alias, String name, String regionId, String address, String contact,
        String businessId, String representativeName, LocalDate openedOn) {

    /** 입력값의 바깥 공백을 없애고 연락처와 사업자 번호의 형식을 확인한다. */
    public AcademyDetails {
        alias = text(alias, 60);
        name = text(name, 120);
        regionId = text(regionId, 10);
        address = text(address, 300);
        contact = text(contact, 30);
        businessId = text(businessId, 12);
        representativeName = text(representativeName, 80);
        if (name != null && AcademyKeys.name(name).isBlank()
                || contact != null && (!contact.matches("[0-9 ()-]+")
                || !AcademyKeys.phone(contact).matches("[0-9]{8,11}"))
                || businessId != null && !businessId.matches("[0-9]{3}-?[0-9]{2}-?[0-9]{5}")) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        if (businessId != null) {
            businessId = businessId.replace("-", "");
        }
    }

    /** 임시저장과 달리 검수 요청에는 필수 입력이 모두 있어야 한다. */
    public void requireComplete(LocalDate today) {
        if (Stream.of(name, regionId, address, contact, businessId, representativeName, openedOn)
                .anyMatch(Objects::isNull) || openedOn.isAfter(today)) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
    }

    /** 담당자 연락처와 원장용 별칭은 검수 대상에서 제외한다. */
    boolean needsReview(AcademyDetails next) {
        return !Objects.equals(name, next.name) || !Objects.equals(regionId, next.regionId)
                || !Objects.equals(address, next.address) || !Objects.equals(businessId, next.businessId)
                || !Objects.equals(representativeName, next.representativeName)
                || !Objects.equals(openedOn, next.openedOn);
    }

    /** 상대방에게 공개할 실제 정보가 달라졌는지 확인한다. */
    boolean changesDisclosure(AcademyDetails next) {
        return !Objects.equals(name, next.name) || !Objects.equals(address, next.address)
                || !Objects.equals(contact, next.contact);
    }

    /** 빈 초안 값은 null로 통일한다. */
    private static String text(String value, int limit) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.length() > limit || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
        return value.strip();
    }

    /** 신청서의 개인 정보를 로그에 출력하지 않는다. */
    @Override
    public String toString() {
        return "AcademyDetails[가림]";
    }
}
