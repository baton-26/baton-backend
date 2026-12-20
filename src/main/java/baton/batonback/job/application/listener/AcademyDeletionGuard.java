package baton.batonback.job.application.listener;

import baton.batonback.academy.api.AcademyDeletionRequested;
import baton.batonback.job.domain.JobDraftRepository;
import baton.batonback.job.domain.JobErrorCode;
import baton.batonback.shared.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 학원 모듈이 구인 테이블을 직접 읽지 않고 삭제 전에 공고를 확인하게 한다. */
@Component
@RequiredArgsConstructor
class AcademyDeletionGuard {

    private final JobDraftRepository drafts;

    /** 학원 삭제 트랜잭션 안에서 즉시 실행해 공고가 남으면 삭제를 취소한다. */
    @EventListener
    public void check(AcademyDeletionRequested event) {
        if (drafts.existsForAcademy(event.academyId())) {
            throw new BusinessException(JobErrorCode.JOB_REQUEST_EXISTS);
        }
    }
}
