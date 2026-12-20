package baton.batonback.job.application.command;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.job.application.query.JobDraftViews;
import baton.batonback.job.application.query.JobDraftViews.Detail;
import baton.batonback.job.application.query.JobDraftViews.Summary;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobDraft;
import baton.batonback.job.domain.JobDraftRepository;
import baton.batonback.platform.CurrentUser;
import baton.batonback.region.api.Regions;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 로그인한 원장과 소유 학원을 확인한 뒤 공고 초안만 처리한다. */
@Service
@RequiredArgsConstructor
@Transactional
public class JobDraftService {

    private final OwnedAcademies academies;
    private final Regions regions;
    private final JobDraftRepository drafts;
    private final JobDraftViews views;
    private final Clock clock;

    /** 학원을 여러 곳 보유한 원장도 자신의 모든 초안을 한 목록으로 받는다. */
    @Transactional(readOnly = true)
    public Slice<Summary> list(CurrentUser user, UUID cursor, int size) {
        return views.list(academies.idsOf(user.require("OWNER")), cursor, size);
    }

    /** 본문과 세 하위 컬렉션을 읽는 동안 다른 버전이 섞이지 않도록 한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(CurrentUser user, UUID id) {
        return views.detail(academies.idsOf(user.require("OWNER")), id);
    }

    /** 학원 인증을 신청하기 전이라도 본인 소유라면 임시 저장을 허용한다. */
    public Detail create(CurrentUser user, UUID academyId, JobDetails details) {
        var containsName = academies.nameCheckForWrite(user.require("OWNER"), academyId);
        var draft = JobDraft.create(academyId, details, now(), containsName, this::validRegion);
        return Detail.saved(drafts.add(draft));
    }

    /** 처음 고른 학원은 고정하고 현재 원장이 본 버전의 양식만 교체한다. */
    public Detail replace(CurrentUser user, UUID id, long version, JobDetails details) {
        var owner = user.require("OWNER");
        var current = drafts.get(id, academies.idsOf(owner));
        var containsName = academies.nameCheckForWrite(owner, current.academyId());
        var next = current.replace(version, details, now(), containsName, this::validRegion);
        return Detail.saved(drafts.update(next));
    }

    /** 읽은 뒤 수정된 공고는 삭제할 수 없다. */
    public void delete(CurrentUser user, UUID id, long version) {
        var current = drafts.get(id, academies.idsOf(user.require("OWNER")));
        current.expect(version);
        drafts.delete(current);
    }

    /** 지역 선택 화면에서 쓰는 읍·면·동 코드는 상위 시군구 ID와 다르다. */
    private boolean validRegion(String id) {
        String district = regions.district(id);
        return district != null && !district.equals(id);
    }

    /** 저장 직후와 재조회 시각을 PostgreSQL의 마이크로초 정밀도로 맞춘다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
