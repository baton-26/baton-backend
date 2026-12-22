package baton.batonback.job.application.command;

import baton.batonback.academy.api.OwnedAcademies;
import baton.batonback.job.api.HiringJobs;
import baton.batonback.job.api.RecommendationJobs;
import baton.batonback.job.domain.JobEvent;
import baton.batonback.job.domain.JobRepository;
import baton.batonback.platform.CurrentUser;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 채용 처리 트랜잭션 안에서 일반 모집 종료와 같은 권한·버전·이력 규칙을 사용한다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class HiringJobService implements HiringJobs {

    private final RecommendationJobs jobs;
    private final OwnedAcademies academies;
    private final JobRepository repository;
    private final JobService service;

    /** 소유 학원, 공고, 강사 프로필, 매칭 순서 중 앞의 두 잠금을 담당한다. */
    @Override
    public void lockForClosing(CurrentUser owner, UUID job) {
        var academy = jobs.academyOf(job);
        academies.forWrite(owner.require("OWNER"), academy);
        repository.lockForClosing(job, academy);
    }

    /** 이미 열려 있는 다른 면접을 건드리지 않고 해당 모집만 종료한다. */
    @Override
    public void close(CurrentUser owner, UUID job, long version) {
        service.change(owner, job, version, JobEvent.Type.CLOSED);
    }
}
