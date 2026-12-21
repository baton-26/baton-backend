package baton.batonback.job.infrastructure.persistence;

import baton.batonback.job.application.query.JobViews.Detail;
import baton.batonback.job.domain.JobConditions;
import baton.batonback.job.domain.JobDetails;
import baton.batonback.job.domain.JobRequest;
import baton.batonback.job.domain.JobSlot;
import baton.batonback.job.infrastructure.persistence.JobRequestJpaEntity.Slot;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** JSONB와 배열, 하위 컬렉션을 원장이 작성한 조건 값으로 변환한다. */
@Component
@RequiredArgsConstructor
public class JobMapper {

    private final JsonMapper json;

    /** 저장 전인 공고는 ID와 학원, 생성 시각을 한 번만 설정한다. */
    JobRequestJpaEntity create(JobRequest job) {
        var row = new JobRequestJpaEntity();
        row.id = job.id();
        row.academyId = job.academyId();
        row.createdAt = job.updatedAt();
        write(row, job);
        return row;
    }

    /** 도메인에서 결정한 상태만 저장하고 잠금 버전은 JPA에 맡긴다. */
    void write(JobRequestJpaEntity row, JobRequest job) {
        var data = job.details();
        var conditions = data.conditions();
        row.status = job.status();
        row.title = data.title();
        row.headcount = data.headcount();
        row.closesAt = data.closesAt();
        row.boardVisible = data.boardVisible();
        row.dutyNote = data.dutyNote();
        row.extraNote = data.extraNote();
        row.workRegionId = conditions.workRegionId();
        row.workType = conditions.workType();
        row.otherSubjectName = conditions.otherSubjectName();
        row.payUnit = conditions.payUnit();
        row.payMin = conditions.payMin();
        row.payMax = conditions.payMax();
        row.termType = conditions.termType();
        row.startOn = conditions.startOn();
        row.startNegotiable = conditions.startNegotiable();
        row.endOn = conditions.endOn();
        row.minCareerMonths = conditions.minCareerMonths();
        row.extraDuties = conditions.extraDuties().toArray(String[]::new);
        row.adjustments = json.writeValueAsString(conditions.adjustments());
        row.conditionVersion = job.conditionVersion();
        row.conditionChangedAt = job.conditionChangedAt();
        row.updatedAt = job.updatedAt();
        sync(row.subjects, conditions.subjects());
        sync(row.grades, conditions.grades());
        sync(row.slots, conditions.slots().stream().map(slot -> new Slot(slot.weekday().shortValue(),
                slot.startMin().shortValue(), slot.endMin().shortValue())).toList());
    }

    /** 변경되지 않은 구간의 DB 식별자와 JPA 컬렉션은 유지한다. */
    private static <T> void sync(Set<T> current, Collection<T> next) {
        current.retainAll(next);
        current.addAll(next);
    }

    /** 공고 변경용 도메인 객체로 복원한다. */
    public JobRequest read(JobRequestJpaEntity row) {
        return new JobRequest(row.id, row.academyId, row.publicNo, row.status, details(row),
                row.conditionVersion, row.conditionChangedAt, row.rowVersion, row.updatedAt);
    }

    /** 상세 조회는 도메인 애그리거트를 만들지 않고 원장용 DTO를 반환한다. */
    public Detail view(JobRequestJpaEntity row) {
        var data = details(row);
        return new Detail(row.id, row.academyId, row.publicNo, row.status, data, row.conditionVersion,
                row.rowVersion, row.updatedAt, data.missingFields());
    }

    /** 원장 본인의 상세 조회와 변경 응답이 동일한 조건 형식을 사용한다. */
    private JobDetails details(JobRequestJpaEntity row) {
        var slots = row.slots.stream().map(s -> new JobSlot((int) s.weekday(), (int) s.startMin(),
                (int) s.endMin())).toList();
        Map<String, String> adjustments = json.readValue(row.adjustments, new TypeReference<Map<String, String>>() {});
        var conditions = new JobConditions(List.copyOf(row.subjects), row.otherSubjectName, List.copyOf(row.grades),
                row.workType, row.workRegionId, slots, row.termType, row.startOn, row.startNegotiable,
                row.endOn, row.payUnit, row.payMin, row.payMax, row.minCareerMonths, List.of(row.extraDuties), adjustments);
        return new JobDetails(row.title, row.headcount, row.closesAt, row.boardVisible,
                row.dutyNote, row.extraNote, conditions);
    }
}
