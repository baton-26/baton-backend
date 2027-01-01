package baton.batonback.matching.application.command;

import baton.batonback.academy.api.DisclosureAcademies;
import baton.batonback.account.api.DisclosureAccounts;
import baton.batonback.audit.api.AuditTrail;
import baton.batonback.matching.domain.matchcase.Disclosure.Side;
import baton.batonback.matching.domain.matchcase.Disclosures;
import baton.batonback.platform.CurrentUser;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 당사자 열람을 허가한 경우에만 원문을 가져온다. 거부 감사도 실제로 커밋한다. */
@Service
@RequiredArgsConstructor
public class PrivateInformation {

    private final TransactionTemplate transactions;
    private final DisclosureAccess access;
    private final DisclosureAcademies schools;
    private final DisclosureAccounts accounts;
    private final Disclosures disclosures;
    private final AuditTrail audit;

    /** 조회한 시점의 원문과 해당 공개 묶음의 버전을 함께 반환한다. */
    public sealed interface Information permits Teacher, School {}

    /** 원장에게는 강사가 공개한 두 항목과 변경 식별 값만 준다. */
    public record Teacher(String name, String phone, String disclosureVersion) implements Information {

        /** 성명과 연락처가 로그에 남지 않도록 가린다. */
        @Override
        public String toString() {
            return "Teacher[가림]";
        }
    }

    /** 강사에게는 공개된 학원 정보와 장소 변경을 구분할 값도 제공한다. */
    public record School(String academyName, String academyContact, String venue,
            String disclosureVersion, String venueRevision) implements Information {

        /** 학원명·담당자 연락처·장소가 로그에 남지 않도록 가린다. */
        @Override
        public String toString() {
            return "School[가림]";
        }
    }

    /** 허용 감사까지 커밋한 후에만 값을 내보낸다. DB 오류는 거부로 바꾸지 않는다. */
    public Information read(CurrentUser user, UUID id) {
        try {
            return transactions.execute(status -> {
                var result = authorized(user, id);
                recordAccess(user, id, AuditTrail.Result.SUCCESS);
                return result;
            });
        } catch (BusinessException denied) {
            // 잠금 중 발견한 자격 상실로 원래 트랜잭션이 롤백된 뒤에 거부 사실만 저장한다.
            transactions.executeWithoutResult(status -> recordAccess(user, id, AuditTrail.Result.DENIED));
            if (denied.errorCode() == CommonErrorCode.AUTH_FORBIDDEN) throw denied;
            throw hidden();
        }
    }

    /** 클라이언트가 직전에 받은 상태와 무관하게 자격을 재검증하고 잠금 안에서 원문을 읽는다. */
    private Information authorized(CurrentUser user, UUID id) {
        var checked = access.check(user, id);
        var status = checked.status();
        if (!status.canViewCounterpart()) throw hidden();
        if (checked.side() == Side.OWNER) {
            var teacher = accounts.disclosed(checked.match().instructor(), checked.instructorVersion());
            if (missing(teacher.name()) || missing(teacher.phone())) throw hidden();
            return new Teacher(teacher.name(), teacher.phone(), status.disclosureVersion());
        }
        var school = schools.disclosed(checked.match().owner(), checked.academy(), checked.academyVersion());
        var venue = disclosures.venue(id);
        if (missing(venue)) venue = school.address();
        if (missing(school.name()) || missing(school.contact()) || missing(venue)) throw hidden();
        return new School(school.name(), school.contact(), venue, status.disclosureVersion(), status.venueRevision());
    }

    /** 일부 항목만 채워진 경우에도 묶음 전체를 숨긴다. */
    private static boolean missing(String value) {
        return value == null || value.isBlank();
    }

    /** 동의 유무와 매칭 존재 여부를 오류로 구별할 수 없게 한다. */
    private static BusinessException hidden() {
        return new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
    }

    /** 면접 식별자와 열람 결과만 기록한다. */
    private void recordAccess(CurrentUser user, UUID id, AuditTrail.Result result) {
        audit.record(new AuditTrail.Event(user.id(), AuditTrail.Target.INTERVIEW, id, AuditTrail.Action.VIEW_PRIVATE,
                AuditTrail.Purpose.INTERVIEW_DISCLOSURE, result));
    }
}
