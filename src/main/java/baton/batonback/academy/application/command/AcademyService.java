package baton.batonback.academy.application.command;

import baton.batonback.academy.api.AcademyChanged;
import baton.batonback.academy.api.AcademyDeletionRequested;
import baton.batonback.academy.application.query.AcademyLists;
import baton.batonback.academy.domain.Academy;
import baton.batonback.academy.domain.AcademyDetails;
import baton.batonback.academy.domain.AcademyRepository;
import baton.batonback.academy.domain.ReviewStatus;
import baton.batonback.academy.domain.Verification;
import baton.batonback.academy.domain.VerificationType;
import baton.batonback.account.api.RecommendationAccounts;
import baton.batonback.platform.CurrentUser;
import baton.batonback.region.api.Regions;
import baton.batonback.shared.BusinessException;
import baton.batonback.shared.CommonErrorCode;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 원장이 관리하는 학원과 본인의 신청 이력만 다룬다. */
@Service
@RequiredArgsConstructor
@Transactional
public class AcademyService {

    private final AcademyRepository repository;
    private final RecommendationAccounts accounts;
    private final AcademyLists lists;
    private final Regions regions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 등록된 여러 학원 중 로그인한 원장의 것만 돌려준다. */
    @Transactional(readOnly = true)
    public Slice<AcademyLists.Summary> owned(CurrentUser user, UUID cursor, int size) {
        return lists.owned(user.require("OWNER"), cursor, size);
    }

    /** 초안과 검수에 필요한 비공개 입력은 소유권 확인 뒤에만 반환한다. */
    @Transactional(readOnly = true)
    public Academy get(CurrentUser user, UUID id) {
        UUID owner = user.require("OWNER");
        Academy academy = repository.get(id);
        academy.requireOwner(owner);
        return academy;
    }

    /** 인증 신청 전에는 빈 초안도 저장할 수 있다. */
    public Academy create(CurrentUser user, AcademyDetails details) {
        UUID owner = user.require("OWNER");
        // 신규 행에는 아직 낙관적 잠금 버전이 없다. 탈퇴 원장의 새 학원이 뒤늦게 남지 않도록 한다.
        if (!accounts.lockActiveOwner(owner)) throw new BusinessException(CommonErrorCode.AUTH_FORBIDDEN);
        validate(details);
        var academy = new Academy(UUID.randomUUID(), owner, details, ReviewStatus.NOT_SUBMITTED, 1, 1, 0);
        repository.add(academy, clock.instant());
        return academy;
    }

    /** 중요한 변경에 확인을 받으면 새 회차로 바로 접수하고 기존 승인 자격을 종료한다. */
    public Academy edit(CurrentUser user, UUID id, Long expected, AcademyDetails details, boolean confirmed) {
        var current = get(user, id);
        current.expect(expected);
        validate(details);
        var next = current.edit(details, confirmed);
        boolean recheck = current.status() == ReviewStatus.APPROVED && next.status() == ReviewStatus.NOT_SUBMITTED;
        if (recheck) {
            next = next.submit(next.verificationVersion(), today());
        }
        var saved = repository.update(next, clock.instant());
        if (recheck) {
            repository.submit(Verification.reverify(saved, clock.instant()));
        }
        if (current.verificationVersion() != saved.verificationVersion() || current.infoVersion() != saved.infoVersion()) {
            events.publishEvent(new AcademyChanged(id, recheck, current.infoVersion() != saved.infoVersion()));
        }
        return saved;
    }

    /** 최초 제출 이력이 있으면 어떤 상태에서도 원장이 삭제할 수 없다. */
    public void delete(CurrentUser user, UUID id, Long version) {
        // 초안 작성 중이라면 그 결과까지 확인한 뒤 삭제 가능 여부를 판단한다.
        var academy = repository.forDeletion(id, user.require("OWNER"));
        academy.expect(version);
        if (academy.status() != ReviewStatus.NOT_SUBMITTED || repository.latest(id).isPresent()) {
            throw new BusinessException(CommonErrorCode.STATE_CONFLICT);
        }
        events.publishEvent(new AcademyDeletionRequested(id));
        repository.delete(id);
    }

    /** 같은 버전으로 대기 중인 건의 중복 요청은 기존 신청 번호를 돌려준다. */
    public Receipt submit(CurrentUser user, UUID id, long expected, int subjectVersion) {
        var academy = get(user, id);
        Verification previous = repository.latest(id).orElse(null);
        if (academy.status() == ReviewStatus.PENDING && previous != null && previous.subjectVersion() == subjectVersion
                && (expected == academy.rowVersion() || expected == academy.rowVersion() - 1)) {
            return receipt(previous, academy);
        }
        academy.expect(expected);
        var saved = repository.update(academy.submit(subjectVersion, today()), clock.instant());
        // 저장된 학원은 이미 PENDING이므로 신청 직전 상태로 최초·보완·반려 후 재신청을 구분한다.
        var review = Verification.submit(academy, previous, clock.instant());
        repository.submit(review);
        return receipt(review, saved);
    }

    /** 본인의 이력만 조회한다. */
    @Transactional(readOnly = true)
    public Slice<AcademyLists.Outcome> history(CurrentUser user, UUID id, UUID cursor, int size) {
        get(user, id);
        return lists.history(id, cursor, size);
    }

    /** 신청자도 과거 정보 사본을 볼 수 있다. 심사자와 메모는 반환하지 않는다. */
    @Transactional(readOnly = true)
    public AcademyDetails submitted(CurrentUser user, UUID id, UUID reviewId) {
        get(user, id);
        var review = repository.review(reviewId);
        if (!id.equals(review.academyId())) {
            throw new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND);
        }
        return review.snapshot();
    }

    /** 신청자에게 내부 메모와 담당자 정보를 넘기지 않는다. */
    private Receipt receipt(Verification review, Academy academy) {
        return new Receipt(review.id(), review.verificationType(), review.roundNo(), review.submittedAt(),
                academy.rowVersion());
    }

    /** 지역 기준은 지역 모듈의 공개 조회만 사용한다. */
    private void validate(AcademyDetails details) {
        if (details == null || details.regionId() != null && regions.district(details.regionId()) == null) {
            throw new BusinessException(CommonErrorCode.REQUEST_INVALID);
        }
    }

    /** 개업일자 검증은 한국의 업무일 기준이다. */
    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")));
    }

    /** 검수 신청 결과를 확인하기 위한 최소 항목이다. */
    public record Receipt(UUID id, VerificationType verificationType, int roundNo, Instant submittedAt,
            long academyVersion) {}
}
