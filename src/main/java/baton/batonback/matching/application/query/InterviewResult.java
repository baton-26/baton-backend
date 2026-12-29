package baton.batonback.matching.application.query;

import baton.batonback.matching.application.query.InterviewViews.Row;
import baton.batonback.matching.application.query.RecommendationResult.Job;
import baton.batonback.matching.application.query.RecommendationResult.Teacher;
import baton.batonback.matching.domain.matchcase.AnonymousSnapshot;
import baton.batonback.matching.domain.matchcase.InterviewSchedule;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 양측 공개 동의 전 면접 응답이다. 강사용 형식에는 장소를 나타내는 필드가 없다. */
public final class InterviewResult {

    /** 응답을 조립하는 정적 메서드만 제공한다. */
    private InterviewResult() {}

    /** 후보 선택 가능 여부는 시각과 현재 조율 상태에 따라 달라진다. */
    public record Candidate(UUID id, Instant startAt, Instant endAt, boolean available) {}

    /** 양측이 보는 목록에는 익명 조건과 현재 회차의 후보만 표시한다. */
    public record Summary(UUID id, UUID roundId, int matchNo, Instant matchedAt, String state, int scheduleVersion,
            String workRegionId, List<String> subjects, List<String> grades, boolean needsProposal,
            List<Candidate> slots, UUID selectedSlotId, boolean awaitingOwnerConfirmation,
            Instant confirmedAt, boolean canReviewDisclosure, boolean academyUnderReview, boolean canCancel) {

        /** 재검수 중에는 기존 선택과 시간을 보존하되 다음 단계로 진행하는 버튼은 비활성화한다. */
        public Summary {
            if (academyUnderReview) {
                needsProposal = false;
                awaitingOwnerConfirmation = false;
                canReviewDisclosure = false;
            }
        }
    }

    /** 상세 응답은 인증된 역할에 따라 결정한다. */
    public sealed interface Detail permits InstructorDetail, OwnerDetail {}

    /** 강사에게는 장소의 종류와 지정 여부도 공개하지 않는다. */
    public record InstructorDetail(Summary summary, Job job, Teacher instructor,
            List<ConditionNotice> conditionChanges) implements Detail {}

    /** 원장은 본인이 지정한 장소 또는 소유 학원의 기본 주소를 확인한다. */
    public record OwnerDetail(Summary summary, Job job, Teacher instructor, String venue,
            List<ConditionNotice> conditionChanges) implements Detail {

        /** 주소를 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "OwnerDetail[가림]";
        }
    }

    /** 일정 제시와 같은 기준으로 조회 시점에 만료 여부를 계산한다. */
    static Summary summary(Row row, AnonymousSnapshot snapshot, List<InterviewSchedule.Slot> slots,
            Instant now, boolean underReview) {
        var schedule = new InterviewSchedule(row.state(), row.version(), null, slots,
                row.selectedSlotId(), row.instructorConfirmedAt(), row.ownerConfirmedAt(), row.firstConfirmedAt());
        var selected = schedule.effectiveSelection(now);
        boolean scheduling = "SCHEDULING".equals(row.state());
        var times = schedule.slots().stream().map(slot -> new Candidate(slot.id(), slot.time().startAt(),
                slot.time().endAt(), !underReview && scheduling && selected == null && slot.upcoming(now))).toList();
        var job = snapshot.offer();
        return new Summary(row.id(), row.roundId(), row.matchNo(), row.matchedAt(), row.state(), row.version(),
                job.region(), job.subjects(), job.grades(), schedule.needsProposal(now), times, selected, scheduling && selected != null,
                row.ownerConfirmedAt(), "CONFIRMED".equals(row.state()) && !"UNDER_REVIEW".equals(row.hiringOutcome()),
                underReview, schedule.canCancel(now));
    }
}
