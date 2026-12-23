package baton.batonback.job.application.command;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.job.api.RecruitmentOpened;
import baton.batonback.job.application.query.JobViews;
import baton.batonback.job.application.query.JobViews.Detail;
import baton.batonback.job.application.query.JobViews.Summary;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobRepository;
import baton.batonback.job.domain.JobRequest;
import baton.batonback.job.domain.JobStatus;
import baton.batonback.platform.CurrentUser;
import baton.batonback.region.api.Regions;
import baton.batonback.shared.Slice;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 로그인한 원장의 공고 변경과 이력 작성을 한 트랜잭션에서 처리한다. */
@Service
@RequiredArgsConstructor
@Transactional
public class JobService {

    private final OwnedAcademies academies;
    private final Regions regions;
    private final JobRepository jobs;
    private final JobViews views;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    /** 소유 학원 전체에서 요청한 상태의 공고만 조회한다. */
    @Transactional(readOnly = true)
    public Slice<Summary> list(CurrentUser user, JobStatus status, UUID cursor, int size) {
        return views.list(academies.idsOf(user.require("OWNER")), status, cursor, size);
    }

    /** 본문과 세 하위 컬렉션을 읽는 동안 다른 버전이 섞이지 않도록 한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(CurrentUser user, UUID id) {
        return views.detail(academies.idsOf(user.require("OWNER")), id);
    }

    /** 학원 인증을 신청하기 전이라도 본인 소유라면 임시 저장을 허용한다. */
    public Detail create(CurrentUser user, UUID academyId, JobDetails details) {
        var rules = academies.forWrite(user.require("OWNER"), academyId);
        var draft = JobRequest.create(academyId, details, now(), rules.containsName(), this::validRegion);
        return Detail.saved(jobs.add(draft));
    }

    /** 처음 고른 학원은 고정하고 현재 원장이 본 버전의 양식만 교체한다. */
    public Detail replace(CurrentUser user, UUID id, long version, JobDetails details) {
        var owner = user.require("OWNER");
        var current = jobs.get(id, academies.idsOf(owner));
        var rules = academies.forWrite(owner, current.academyId());
        var next = current.replace(version, details, now(), rules.containsName(), this::validRegion);
        return Detail.saved(jobs.update(next));
    }

    /** 동일한 상태를 다시 저장하지 않으며, 쓰기 충돌이 나면 이력도 남기지 않는다. */
    public Detail change(CurrentUser user, UUID id, long version, JobEvent.Type event) {
        var owner = user.require("OWNER");
        var current = jobs.get(id, academies.idsOf(owner));
        var rules = academies.forWrite(owner, current.academyId());
        var next = current.change(event, version, now(), rules.approved(), rules.containsName(), this::validRegion);
        if (current.equals(next)) {
            return Detail.saved(current);
        }
        var saved = jobs.update(next);
        jobs.record(JobEvent.recorded(saved, owner, event));
        if (event == JobEvent.Type.OPENED || event == JobEvent.Type.RESUMED) {
            events.publishEvent(new RecruitmentOpened(id));
        }
        return Detail.saved(saved);
    }

    /** 공고 소유자만 마감을 늘릴 수 있다. 모집 상태와 조건 버전은 그대로 둔다. */
    public Detail extendDeadline(CurrentUser user, UUID id, long version, Instant closesAt) {
        var current = jobs.get(id, academies.idsOf(user.require("OWNER")));
        return Detail.saved(jobs.update(current.extendDeadline(version, closesAt, now())));
    }

    /** 읽은 뒤 수정된 공고는 삭제할 수 없다. */
    public void delete(CurrentUser user, UUID id, long version) {
        var current = jobs.get(id, academies.idsOf(user.require("OWNER")));
        current.requireDraft(version);
        jobs.delete(current);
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
