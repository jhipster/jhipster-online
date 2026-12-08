package io.github.jhipster.online.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.repository.GenerationTaskRepository;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Reviewer probes for the generation_task persistence. */
@IntegrationTest
class GenerationTaskProbeIT {

    @Autowired
    private GenerationTaskService service;

    @Autowired
    private LogsService logsService;

    @Autowired
    private GenerationTaskRepository repository;

    @AfterEach
    void cleanUp() {
        repository.deleteAll();
    }

    /** JdlResource builds applyJdlId = kebabCaseJdlName(jdl) + "-" + System.nanoTime(): often longer than 36. */
    @Test
    void applyJdlIdLongerThan36CharactersKeepsItsLogs() {
        String id = "jhipster-sample-application" + "-" + System.nanoTime();
        System.out.println("PROBE id length " + id.length());
        logsService.addLog(id, "JDL Model is going to be applied to org/project");
        String logs = null;
        Throwable error = null;
        try {
            logs = logsService.getLogs(id);
        } catch (Throwable t) {
            error = t;
            System.out.println("PROBE getLogs threw " + t);
        }
        assertThat(error).isNull();
        assertThat(logs).isEqualTo("JDL Model is going to be applied to org/project\n");
    }

    /** CiCdResource ids: "ci-" + nanoTime, GeneratorResource ids: UUID. Both fit. */
    @Test
    void ciCdIdFits() {
        String id = "ci-" + System.nanoTime();
        logsService.addLog(id, "x");
        assertThat(logsService.getLogs(id)).isEqualTo("x\n");
    }

    /** Lines appended while a flush runs must not be lost. */
    @Test
    void noLineLostWhileFlushing() throws Exception {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "probe");
        AtomicBoolean done = new AtomicBoolean();
        Thread flusher = new Thread(() -> {
            while (!done.get()) {
                service.flushAll();
            }
        });
        flusher.start();
        int lines = 3000;
        for (int i = 0; i < lines; i++) {
            service.appendLog(id, "l" + i);
        }
        done.set(true);
        flusher.join();
        // Read through the service, as the website and get_task do: it waits for a flush still in progress on the
        // scheduler's thread. A second flushAll() would return at once while that flush holds the pending lines.
        GenerationTask task = service.findForUser(id, "alice").orElseThrow();
        long expected = 0;
        for (int i = 0; i < lines; i++) {
            expected += ("l" + i).length() + 1;
        }
        System.out.println("PROBE logLength " + task.getLogLength() + " expected " + expected);
        assertThat(task.getLogLength()).isEqualTo(expected);
    }

    /** A task left RUNNING (instance restart, crash before markSucceeded/Failed) blocks the user's quota. */
    @Test
    void staleRunningTaskBlocksTheUser() {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "probe");
        service.markRunning(id);
        GenerationTask task = repository.findById(id).orElseThrow();
        task.setCreatedDate(java.time.Instant.now().minus(java.time.Duration.ofDays(2)));
        repository.saveAndFlush(task);
        System.out.println("PROBE active tasks for alice with a 2-day-old RUNNING task: " + service.countActiveTasks("alice"));
    }
}
