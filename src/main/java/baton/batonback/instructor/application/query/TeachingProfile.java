package baton.batonback.instructor.application.query;

import baton.batonback.instructor.api.RecommendationInstructors.Profile;
import baton.batonback.instructor.api.RecommendationInstructors.Slot;
import baton.batonback.instructor.api.RecommendationInstructors.Teaching;
import baton.batonback.instructor.domain.InstructorProfile;
import java.util.HashMap;
import java.util.Map;

/** 신규 추천과 프로필 변경 양쪽에서 같은 기준으로 조건을 꺼낸다. */
public final class TeachingProfile {

    /** 변환 함수만 제공한다. */
    private TeachingProfile() {}

    /** 아직 필수 조건을 갖추지 않은 임시 프로필에는 추천용 조건이 없다. */
    public static Profile from(InstructorProfile profile) {
        if (profile.completedAt() == null) return null;
        var p = profile.preferences();
        Map<String, Long> pay = new HashMap<>();
        if (p.minHourlyPay() != null) pay.put("HOURLY", p.minHourlyPay());
        if (p.minMonthlyPay() != null) pay.put("MONTHLY", p.minMonthlyPay());
        if (p.minLessonPay() != null) pay.put("PER_LESSON", p.minLessonPay());
        return new Profile(profile.accountId(), profile.conditionVersion(), profile.conditionChangedAt(),
                p.teaching().stream().map(t -> new Teaching(t.subjectCode(), t.gradeCode())).toList(),
                p.regions(), p.slots().stream().map(s -> new Slot(s.weekday(), s.startMin(), s.endMin())).toList(),
                p.workTypes(), p.termType(), p.availableFrom(), p.startNegotiable(), p.availableUntil(),
                Map.copyOf(pay), p.careerMonths(), p.extraDuties(), p.adjustments());
    }
}
