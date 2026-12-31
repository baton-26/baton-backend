package baton.batonback.notification.domain.inbox;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static baton.batonback.notification.domain.inbox.NotificationKind.Category.ACCOUNT;
import static baton.batonback.notification.domain.inbox.NotificationKind.Category.INTERVIEW;
import static baton.batonback.notification.domain.inbox.NotificationKind.Category.RECOMMENDATION;

/** 상대방 정보나 내부 처리 사유를 조합하지 않고, 사건별로 회원에게 공개할 문구만 정의한다. */
public enum NotificationKind {
    NEW_MATCH(RECOMMENDATION, "새 추천이 도착했어요", "추천 조건과 응답 기한을 확인해 주세요."),
    RECONFIRM_REQUEST(RECOMMENDATION, "추천 조건이 변경됐어요", "변경된 조건을 확인하고 다시 응답해 주세요."),
    RESPONSE_DUE_SOON(RECOMMENDATION, "응답 기한이 다가와요", "기한 전에 면접 희망 여부를 알려 주세요."),
    MATCH_ENDED(RECOMMENDATION, "추천이 종료됐어요", "이번 추천은 면접으로 이어지지 않았어요."),
    CONDITION_ENDED(RECOMMENDATION, "추천이 종료됐어요", "변경된 조건이 맞지 않아 추천이 종료됐어요."),
    OPERATOR_NOTICE(RECOMMENDATION, "운영 안내가 도착했어요", "관련 공고 또는 매칭의 안내를 확인해 주세요."),
    JOB_AUTO_PAUSED(RECOMMENDATION, "모집이 중지됐어요", "마감 시각이 지나 모집이 자동으로 중지됐어요."),

    MATCHED(INTERVIEW, "양쪽 모두 면접을 희망했어요", "면접 일정을 조율해 주세요."),
    SLOT_SELECT_REQUEST(INTERVIEW, "면접 후보 시간이 도착했어요", "가능한 시간을 선택하거나 다른 일정을 요청해 주세요."),
    SLOT_REPROPOSE_REQUEST(INTERVIEW, "새 면접 시간이 필요해요", "이전 후보 시간이 모두 지나 새 후보 시간을 제시해 주세요."),
    SLOT_SELECTED(INTERVIEW, "강사가 시간을 선택했어요", "선택한 시간을 확인하고 면접 일정을 확정해 주세요."),
    OTHER_SLOTS_REQUESTED(INTERVIEW, "다른 일정 요청이 왔어요", "새 면접 후보 시간을 제시해 주세요."),
    INTERVIEW_CONFIRMED(INTERVIEW, "면접 일정이 확정됐어요", "면접 화면에서 일정을 확인해 주세요."),
    INTERVIEW_RESCHEDULED(INTERVIEW, "면접 일정을 다시 조율해요", "면접 화면에서 변경된 일정을 확인해 주세요."),
    CONDITION_CHANGE_NOTICE(INTERVIEW, "조건이 변경됐어요", "면접은 유지돼요. 변경된 조건을 확인해 주세요."),
    INTERVIEW_PLACE_CHANGED(INTERVIEW, "면접 장소가 변경됐어요", "정보 공개 화면에서 장소를 확인해 주세요."),
    INTERVIEW_CANCELLED(INTERVIEW, "면접이 취소됐어요", "예정된 면접이 취소됐어요."),
    INTERVIEW_CONDITION_CANCELLED(INTERVIEW, "면접이 취소됐어요", "조건 변경으로 필수 조건이 맞지 않아 면접이 취소됐어요."),
    DISCLOSURE_READY(INTERVIEW, "양쪽 모두 정보 공개에 동의했어요", "정보 공개 화면에서 현재 열람 가능한 정보를 확인해 주세요."),
    INTERVIEW_NOT_HELD(INTERVIEW, "면접이 진행되지 않았어요", "면접 미진행으로 매칭이 종료됐어요."),
    RESULT_RECORD_REQUEST(INTERVIEW, "채용 결과를 알려 주세요", "면접 후 결정한 결과를 기록해 주세요."),
    NOT_HIRED(INTERVIEW, "채용 결과가 도착했어요", "이번 면접은 채용으로 이어지지 않았어요."),
    HIRING_CONFIRM_REQUEST(INTERVIEW, "채용 기록을 확인해 주세요", "결과 화면에서 확인 기한과 미응답 시 처리 방법을 확인해 주세요."),
    HIRING_CONFIRMED(INTERVIEW, "채용이 확정됐어요", "결과 화면에서 확정된 내용을 확인해 주세요."),
    HIRING_DISPUTED(INTERVIEW, "채용 기록에 이의가 접수됐어요", "운영자가 채용 기록을 검토해요."),
    HIRING_DISPUTE_RESOLVED(INTERVIEW, "채용 이의 검토가 끝났어요", "최종 결과를 확인해 주세요."),
    HIRING_REVIEW_REQUIRED(INTERVIEW, "채용 결과 확인이 필요해요", "결과 화면에서 진행 상태를 확인해 주세요."),
    HIRING_REVIEW_RESOLVED(INTERVIEW, "채용 결과 검토가 끝났어요", "결과 화면에서 처리 결과를 확인해 주세요."),

    VERIFICATION_RESULT(ACCOUNT, "학원 인증 결과가 도착했어요", "내 학원에서 검수 결과를 확인해 주세요."),
    PROFILE_CHECK(ACCOUNT, "프로필 확인이 필요해요", "내 프로필을 확인해 주세요."),
    REPORT_RESOLVED(ACCOUNT, "신고 처리가 완료됐어요", "회원 보호 화면에서 접수 번호로 결과를 확인해 주세요."),
    ACCOUNT_NOTICE(ACCOUNT, "계정 안내가 있어요", "서비스 이용 안내를 확인해 주세요."),
    ACCOUNT_WARNING(ACCOUNT, "계정에 경고가 등록됐어요", "서비스 이용 규칙을 확인해 주세요."),
    ACCOUNT_SUSPENDED(ACCOUNT, "계정 이용이 정지됐어요", "계정의 이용 상태를 확인해 주세요."),
    SUSPENSION_REVOKED(ACCOUNT, "이용 정지가 해제됐어요", "계정의 이용 상태를 확인해 주세요."),
    PRIVACY_CLEANUP_FAILED(ACCOUNT, "개인정보 정리에 실패했어요", "발생 시각에 해당하는 서버의 정리 작업 기록을 확인해 주세요."),
    SERVICE_NOTICE(ACCOUNT, "서비스 알림이 있어요", "새 안내가 도착했어요.");

    /** 알림함 탭에 표시할 분류다. 이메일 수신 설정과 별개다. */
    public enum Category { RECOMMENDATION, INTERVIEW, ACCOUNT }

    private static final Map<String, NotificationKind> BY_CODE = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(Enum::name, Function.identity()));

    private final Category category;
    private final String title;
    private final String summary;

    /** 저장된 알림 종류를 회원용 분류와 고정 문구에 연결한다. */
    NotificationKind(Category category, String title, String summary) {
        this.category = category;
        this.title = title;
        this.summary = summary;
    }

    /** 새 버전에서 추가된 코드를 모르는 경우에도 내부 문자열을 노출하지 않는다. */
    public static NotificationKind from(String code) {
        return BY_CODE.getOrDefault(code, SERVICE_NOTICE);
    }

    /** 분류가 정해진 종류만 DB 조회 조건으로 사용한다. */
    public static List<String> codesFor(Category category) {
        return Arrays.stream(values()).filter(kind -> kind.category == category).map(Enum::name).toList();
    }

    /** 알림함 분류를 반환한다. */
    public Category category() {
        return category;
    }

    /** 회원이 보는 제목을 반환한다. */
    public String title() {
        return title;
    }

    /** 회원이 보는 요약을 반환한다. */
    public String summary() {
        return summary;
    }
}
