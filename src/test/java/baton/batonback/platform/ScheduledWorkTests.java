package baton.batonback.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 두 버전이 동시에 실행될 때 호스트가 보는 작업 인계 신호를 검증한다. */
class ScheduledWorkTests {

    @TempDir
    Path root;

    /** 기존 단일 서버에서는 기동 즉시, 대기 서버는 인계 뒤 여러 정기 작업이 겹쳐도 한 번만 실행한다. */
    @Test
    void runsStartupOnceOnFirstActivation() throws Exception {
        var owner = root.resolve("owner");
        var count = new AtomicInteger();
        var single = new ScheduledWork("", owner, root);
        single.onActivation(count::incrementAndGet);
        assertThat(count.get()).isOne();
        single.run(() -> {});
        assertThat(count.get()).isOne();

        Files.writeString(owner, "backend-blue");
        var green = new ScheduledWork("backend-green", owner, root);
        green.onActivation(count::incrementAndGet);
        Files.writeString(owner, "paused-backend-blue");
        green.run(() -> {});
        assertThat(count.get()).isOne();
        Files.writeString(owner, "backend-green");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> green.run(() -> {}));
            var second = pool.submit(() -> green.run(() -> {}));
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        }
        assertThat(count.get()).isEqualTo(2);
        assertThat(root.resolve("baton-jobs-busy")).doesNotExist();
    }

    /** 기존 배포는 담당 파일 없이도 동작하고 잘못된 관리 설정은 시작하지 못한다. */
    @Test
    void legacyAndInvalidConfiguration() throws IOException {
        Path owner = root.resolve("owner");
        var count = new AtomicInteger();
        new ScheduledWork("", owner, root).run(count::incrementAndGet);
        assertThat(count.get()).isOne();
        assertThat(root.resolve("baton-jobs-ready")).doesNotExist();
        assertThatThrownBy(() -> new ScheduledWork("backend", owner, root))
                .isInstanceOf(IllegalStateException.class);
        Files.writeString(owner, "backend");
        assertThatThrownBy(() -> new ScheduledWork("", owner, root))
                .isInstanceOf(IllegalStateException.class);
        Files.writeString(owner, "unknown");
        assertThatThrownBy(() -> new ScheduledWork("unknown", owner, root))
                .isInstanceOf(IllegalStateException.class);
    }

    /** 대기열에 먼저 들어간 메일도 실행 시점에 담당이 다르면 발송하지 않는다. */
    @Test
    void handoverChecksAtExecutionTime() throws IOException {
        Path owner = Files.writeString(root.resolve("owner"), "backend-blue\n");
        var blue = new ScheduledWork("backend-blue", owner, Files.createDirectory(root.resolve("blue")));
        var green = new ScheduledWork("backend-green", owner, Files.createDirectory(root.resolve("green")));
        var count = new AtomicInteger();
        Runnable pending = () -> blue.run(count::incrementAndGet);
        green.run(count::incrementAndGet);
        Files.writeString(owner, "paused");
        pending.run();
        green.run(count::incrementAndGet);
        assertThat(count.get()).isZero();
        Files.writeString(owner, "backend-green");
        pending.run();
        green.run(count::incrementAndGet);
        assertThat(count.get()).isOne();
        Files.delete(owner);
        assertThatThrownBy(() -> green.run(count::incrementAndGet)).isInstanceOf(UncheckedIOException.class);
        assertThat(count.get()).isOne();
        assertThat(root.resolve("green/baton-jobs-busy")).doesNotExist();
    }

    /** 메일 발송 도중 다른 업무가 실패해도 기존 발송이 끝날 때까지 인계를 막는다. */
    @Test
    void lastWorkerClearsBusyEvenAfterException() throws Exception {
        Path owner = Files.writeString(root.resolve("owner"), "backend");
        Path busy = root.resolve("baton-jobs-busy");
        var work = new ScheduledWork("backend", owner, root);
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var mail = pool.submit(() -> work.run(() -> {
                started.countDown();
                try {
                    assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    throw new AssertionError(interrupted);
                }
            }));
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> work.run(() -> {
                    throw new IllegalStateException("job failed");
                })).isInstanceOf(IllegalStateException.class);
                Files.writeString(owner, "paused");
                assertThat(busy).exists();
            } finally {
                finish.countDown();
            }
            mail.get(5, TimeUnit.SECONDS);
            assertThat(busy).doesNotExist();
        }
    }
}
