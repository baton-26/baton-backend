package baton.batonback.platform;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 배포 중 정기 작업을 한 버전만 실행한다. 담당 파일은 호스트가 교체하고 앱은 읽기만 한다.
 * 업무별 DB 잠금과 재시도는 유지한다. 요청에서 바로 시작한 작업에는 적용하지 않는다.
 */
@Component
public class ScheduledWork {

    private final String slot;
    private final Path owner;
    private final Path busy;
    private final ConcurrentLinkedQueue<Runnable> startupTasks = new ConcurrentLinkedQueue<>();
    private int running;

    /** 단일 서비스 배포에서는 슬롯 설정과 공유 디렉터리가 필요 없다. */
    @Autowired
    ScheduledWork(@Value("${baton.scheduler.slot:}") String slot) throws IOException {
        this(slot, Path.of("/run/baton-jobs/owner"), Path.of("/tmp"));
    }

    /** 배포 도구가 기동 시 슬롯과 인계 기능을 확인할 수 있도록 컨테이너 내부에만 표시한다. */
    ScheduledWork(String slot, Path owner, Path temporary) throws IOException {
        this.slot = slot;
        this.owner = owner;
        this.busy = temporary.resolve("baton-jobs-busy");
        if (slot.isEmpty()) {
            // 공유 파일은 있는데 환경변수만 누락되면 두 버전이 모두 실행할 수 있다.
            if (!Files.notExists(owner)) {
                throw new IllegalStateException("정기 작업 슬롯이 누락되었습니다.");
            }
            return;
        }
        if (!slot.matches("backend(-blue|-green)?") || !Files.isRegularFile(owner) || !Files.isReadable(owner)) {
            throw new IllegalStateException("정기 작업 담당 설정을 확인하세요.");
        }
        Files.writeString(temporary.resolve("baton-jobs-ready"), slot);
    }

    /** 담당 서버는 즉시 실행하고, 배포 대기 서버는 인계 뒤 첫 작업에서 한 번만 실행한다. */
    public void onActivation(Runnable task) {
        startupTasks.add(task);
        runIfActive(this::drainStartupTasks);
    }

    /** 여러 작업이 동시에 시작해도 각 기동 작업은 한 스레드만 가져간다. */
    private void drainStartupTasks() {
        Runnable task;
        while ((task = startupTasks.poll()) != null) {
            task.run();
        }
    }

    /** 실제 작업 스레드에서 확인한다. 대기 중 담당이 바뀌면 다음 주기에 새 담당이 DB를 조회한다. */
    public void run(Runnable task) {
        runIfActive(() -> {
            drainStartupTasks();
            task.run();
        });
    }

    /** 기동 작업과 정기 작업에 같은 배포 인계 보호를 적용한다. */
    private void runIfActive(Runnable task) {
        if (slot.isEmpty()) {
            task.run();
            return;
        }
        enter();
        try {
            if (slot.equals(Files.readString(owner).strip())) {
                task.run();
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("정기 작업 담당을 확인할 수 없습니다.", failure);
        } finally {
            leave();
        }
    }

    /** 담당을 읽기 전에 실행 표시를 만든다. 인계가 그 사이에 시작되면 대기하거나 실행을 건너뛴다. */
    private synchronized void enter() {
        if (running == 0) {
            try {
                Files.createFile(busy);
            } catch (IOException failure) {
                throw new UncheckedIOException("정기 작업 실행 표시 실패", failure);
            }
        }
        running++;
    }

    /** 메일과 일반 작업이 겹쳐도 마지막 작업이 반환한 뒤에만 대기 상태가 된다. */
    private synchronized void leave() {
        if (--running == 0) {
            try {
                Files.delete(busy);
            } catch (IOException failure) {
                throw new UncheckedIOException("정기 작업 종료 표시 실패", failure);
            }
        }
    }
}
