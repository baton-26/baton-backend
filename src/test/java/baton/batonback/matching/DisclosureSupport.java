package baton.batonback.matching;

import baton.batonback.account.application.command.InstructorContactService;
import baton.batonback.matching.application.command.DisclosureService;
import baton.batonback.matching.domain.matchcase.Disclosure.Preview;
import baton.batonback.matching.domain.matchcase.InterviewSchedule.Seen;
import baton.batonback.platform.CurrentUser;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/** 외부 발송 없이 인증 필터와 실제 두 계정으로 공개 동의를 확인한다. */
abstract class DisclosureSupport extends InterviewSupport {

    protected static final String CONTACT = "/api/v1/accounts/me/contact";
    protected static final String NAME = "테스트강사";
    protected static final String PHONE = "01000000001";
    @Autowired protected DisclosureService disclosure;
    @Autowired protected InstructorContactService contacts;
    @Autowired protected JsonMapper json;

    /** 강사 정보를 등록하고 일정을 확정하되 동의는 하지 않는다. */
    protected Seen confirmed() {
        contacts.change(instructor(), 1, NAME, PHONE);
        return new Seen(1, "CONFIRMED", confirmInterview());
    }

    /** 현재 본인 정보와 일정을 대조할 메타데이터만 가져온다. */
    protected Preview preview(CurrentUser viewer) {
        return disclosure.preview(viewer, id).preview();
    }

    /** 양측이 순서대로 공개한 상태를 만든다. */
    protected Seen agreed() {
        var current = confirmed();
        assertThat(disclosure.consent(owner, id, preview(owner)).bothConsented()).isFalse();
        assertThat(disclosure.consent(instructor(), id, preview(instructor())).bothConsented()).isTrue();
        return current;
    }

    /** 해당 면접의 종료되지 않은 동의 개수다. */
    protected int active() {
        return count("select count(*) from disclosure_consent where case_id=? and ended_at is null");
    }

    /** 실제 브라우저에서 호출할 본인 미리보기나 상태를 조회한다. */
    protected ResultActions read(UUID member, String suffix) throws Exception {
        return mvc.perform(get("/api/v1/interviews/" + id + "/disclosure" + suffix)
                .header("Authorization", bearer(member)));
    }

    /** 요청 본문에 실제 개인정보 없이 확인 정보와 체크박스만 담는다. */
    protected ResultActions agree(UUID member, Preview seen) throws Exception {
        return decision(member, "disclosure/consent",
                "{\"agree\":true,\"preview\":" + json.writeValueAsString(seen) + "}");
    }

    /** 강사 본인 연락처 변경 API를 호출한다. */
    protected ResultActions edit(UUID member, int version, String phone) throws Exception {
        return mvc.perform(patch(CONTACT).header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"%s","phone":"%s","infoVersion":%d}
                        """.formatted(NAME, phone, version)));
    }
}
