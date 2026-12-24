package baton.batonback.academy.infrastructure.persistence;

import baton.batonback.academy.domain.Academy;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.Verification;
import baton.batonback.shared.AcademyKeys;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 현재 학원 정보와 변경하지 않는 제출 사본을 각각 변환한다. */
@Component
@RequiredArgsConstructor
class AcademyMapper {

    private final JsonMapper json;

    /** 학원 행을 현재 업무 상태로 복원한다. */
    Academy read(AcademyJpaEntity row) {
        var details = new AcademyDetails(row.alias, row.name, row.regionId, row.address, row.contact,
                row.businessId, row.representativeName, row.openedOn);
        return new Academy(row.id, row.ownerId, details, row.verificationStatus,
                row.verificationVersion, row.infoVersion, row.rowVersion);
    }

    /** @Version은 JPA가 생성하고 갱신한다. */
    void write(AcademyJpaEntity row, Academy academy, Instant now) {
        if (row.id == null) {
            row.id = academy.id();
            row.ownerId = academy.ownerId();
            row.createdAt = now;
        }
        var data = academy.details();
        row.alias = data.alias();
        row.name = data.name();
        row.nameKey = AcademyKeys.name(data.name());
        row.regionId = data.regionId();
        row.address = data.address();
        row.contact = data.contact();
        row.contactKey = AcademyKeys.phone(data.contact());
        row.businessId = data.businessId();
        row.representativeName = data.representativeName();
        row.openedOn = data.openedOn();
        row.verificationStatus = academy.status();
        row.verificationVersion = academy.verificationVersion();
        row.infoVersion = academy.infoVersion();
        row.updatedAt = now;
    }

    /** 현재 학원에서 재구성하지 않고 JSONB에 저장된 당시 신청서를 읽는다. */
    Verification read(VerificationJpaEntity row) {
        var decision = row.status == ReviewStatus.PENDING ? null : new Verification.Decision(row.status,
                row.checkBasicInfo, row.checkBusiness, row.checkAuthority, row.reason, row.internalNote);
        return new Verification(row.id, row.academyId, row.rootCaseId, row.verificationType,
                row.roundNo, row.subjectVersion, json.readValue(row.submittedSnapshot, AcademyDetails.class),
                row.submittedAt, row.status, decision, row.reviewedBy, row.reviewedAt, row.rowVersion);
    }

    /** 새 회차에 한해 당시 신청 내용을 확정한다. */
    VerificationJpaEntity submission(Verification review) {
        var row = new VerificationJpaEntity();
        row.id = review.id();
        row.academyId = review.academyId();
        row.kind = "ACADEMY";
        row.rootCaseId = review.rootCaseId();
        row.verificationType = review.verificationType();
        row.roundNo = review.roundNo();
        row.subjectVersion = review.subjectVersion();
        row.submittedSnapshot = json.writeValueAsString(review.snapshot());
        row.submittedAt = review.submittedAt();
        row.status = review.status();
        return row;
    }

    /** 심사 뒤에도 신청 당시 스냅샷과 회차는 바꾸지 않는다. */
    void recordDecision(VerificationJpaEntity row, Verification review) {
        var decision = review.decision();
        row.status = review.status();
        row.checkBasicInfo = decision.checkBasicInfo();
        row.checkBusiness = decision.checkBusiness();
        row.checkAuthority = decision.checkAuthority();
        row.reason = decision.reason();
        row.internalNote = decision.internalNote();
        row.reviewedAt = review.reviewedAt();
        row.reviewedBy = review.reviewer();
    }
}
