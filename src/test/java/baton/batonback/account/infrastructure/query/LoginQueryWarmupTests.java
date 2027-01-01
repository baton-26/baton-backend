package baton.batonback.account.infrastructure.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import baton.batonback.account.application.port.LoginQuery;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 실제 기동 콜백을 사용해 후보 선택, 단일 조회 및 준비 실패 처리를 확인한다. */
class LoginQueryWarmupTests {

    private final LoginQuery query = mock(LoginQuery.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(LoginQuery.class, () -> query)
            .withUserConfiguration(LoginQueryWarmup.class);

    /** 조회 결과가 없어도 두 색상 모두 회원 상태를 한 번만 읽고 기동한다. */
    @ParameterizedTest
    @ValueSource(strings = {"backend-blue", "backend-green"})
    void warmsOncePerSlot(String slot) {
        context.withPropertyValues("baton.scheduler.slot=" + slot).run(started -> {
            assertThat(started).hasNotFailed();
            verify(query).find(any(UUID.class));
            verifyNoMoreInteractions(query);
        });
    }

    /** 슬롯 미설정 환경과 최초 이전 전의 기존 백엔드에서는 조회하지 않는다. */
    @Test
    void skipsNonSlotDeployments() {
        context.run(started -> assertThat(started).hasNotFailed());
        context.withPropertyValues("baton.scheduler.slot=backend")
                .run(started -> assertThat(started).hasNotFailed());
        verifyNoInteractions(query);
    }

    /** 조회 예외가 발생하면 준비에 성공한 것으로 처리하지 않는다. */
    @Test
    void abortsStartupOnFailure() {
        var unavailable = new IllegalStateException("회원 상태 조회 실패");
        when(query.find(any(UUID.class))).thenThrow(unavailable);

        context.withPropertyValues("baton.scheduler.slot=backend-green").run(failed -> {
            assertThat(failed).hasFailed();
            assertThat(failed.getStartupFailure()).isSameAs(unavailable);
        });
    }
}
