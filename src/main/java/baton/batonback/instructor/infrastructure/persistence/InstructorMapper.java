package baton.batonback.instructor.infrastructure.persistence;

import baton.batonback.instructor.domain.ExcludedAcademy;
import baton.batonback.instructor.domain.InstructorProfile;
import baton.batonback.instructor.domain.Preferences;
import baton.batonback.instructor.domain.SubjectGrade;
import baton.batonback.instructor.domain.WeeklySlot;
import baton.batonback.shared.AcademyKeys;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 프로필 DB 형식과 정렬된 도메인 값을 상호 변환한다. */
@Component
@RequiredArgsConstructor
class InstructorMapper {

    private final JsonMapper json;

    /** 배열과 조정 여부를 값으로 읽고 과목·지역·시간과 묶는다. */
    InstructorProfile read(InstructorJpaEntity row, List<SubjectGrade> subjects, List<String> regions,
            List<WeeklySlot> slots) {
        Map<String, String> changes = json.readValue(row.adjustments, new TypeReference<Map<String, String>>() {});
        var preferences = new Preferences(row.careerMonths, row.termType, row.availableFrom, row.startNegotiable,
                row.availableUntil, List.of(row.workTypes), row.minHourlyPay, row.minMonthlyPay, row.minLessonPay,
                row.extraDuties == null ? List.of() : List.of(row.extraDuties), row.otherSubjectName,
                changes, subjects, regions, slots);
        return new InstructorProfile(row.accountId, preferences, row.intro, row.scheduleNote, row.searchStatus,
                row.conditionVersion, row.conditionChangedAt, row.completedAt, row.updatedAt);
    }

    /** 업무 규칙이 결정한 프로필 내용만 저장 행에 옮긴다. */
    void write(InstructorJpaEntity row, InstructorProfile profile) {
        var data = profile.preferences();
        row.careerMonths = data.careerMonths();
        row.termType = data.termType();
        row.availableFrom = data.availableFrom();
        row.startNegotiable = data.startNegotiable();
        row.availableUntil = data.availableUntil();
        row.workTypes = data.workTypes().toArray(String[]::new);
        row.minHourlyPay = data.minHourlyPay();
        row.minMonthlyPay = data.minMonthlyPay();
        row.minLessonPay = data.minLessonPay();
        row.extraDuties = data.extraDuties().toArray(String[]::new);
        row.otherSubjectName = data.otherSubjectName();
        row.adjustments = json.writeValueAsString(data.adjustments());
        row.intro = profile.intro();
        row.scheduleNote = profile.scheduleNote();
        row.searchStatus = profile.status();
        row.conditionVersion = profile.conditionVersion();
        row.conditionChangedAt = profile.conditionChangedAt();
        row.completedAt = profile.completedAt();
        row.updatedAt = profile.updatedAt();
    }

    /** 원문과 추천용 비교 키를 같은 시점에 만든다. */
    ExcludedAcademyJpaEntity exclusion(UUID id, ExcludedAcademy data) {
        var row = new ExcludedAcademyJpaEntity();
        row.id = data.id();
        row.instructorId = id;
        row.academyName = data.academyName();
        row.regionId = data.regionId();
        row.phone = data.phone();
        row.nameKey = AcademyKeys.name(data.academyName());
        row.phoneKey = AcademyKeys.phone(data.phone());
        row.createdAt = data.createdAt();
        return row;
    }
}
