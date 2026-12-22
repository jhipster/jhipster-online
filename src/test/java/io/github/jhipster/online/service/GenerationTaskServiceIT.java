/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 *
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.jhipster.online.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import io.github.jhipster.online.repository.GenerationTaskRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class GenerationTaskServiceIT {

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

    @Test
    void websiteFlowCreatesItsTaskAndReadsOnlyNewLines() {
        String id = UUID.randomUUID().toString();
        logsService.addLog(id, "Creating `.yo-rc.json` file");
        logsService.addLog(id, "Running JHipster");

        assertThat(logsService.getLogs(id)).isEqualTo("Creating `.yo-rc.json` file\nRunning JHipster\n");
        assertThat(logsService.getLogs(id)).isNull();

        logsService.addLog(id, LogsService.GENERATION_FINISHED);
        assertThat(logsService.getLogs(id)).isEqualTo("Generation finished\n");

        GenerationTask task = repository.findById(id).orElseThrow();
        assertThat(task.getTool()).isEqualTo(GenerationTaskService.WEBSITE_TOOL);
        assertThat(task.getUserLogin()).isNull();
        assertThat(task.getStatus()).isEqualTo(GenerationTaskStatus.SUCCEEDED);
        assertThat(task.getFinishedDate()).isNotNull();
    }

    @Test
    void failedFlowIsMarkedFailed() {
        String id = UUID.randomUUID().toString();
        logsService.addLog(id, "Error during generation: boom");
        logsService.addLog(id, LogsService.GENERATION_FAILED);

        assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(GenerationTaskStatus.FAILED);
    }

    @Test
    void readingAnUnknownTaskCreatesNothing() {
        String id = UUID.randomUUID().toString();
        assertThat(logsService.getLogs(id)).isNull();
        assertThat(repository.findById(id)).isEmpty();
    }

    @Test
    void aTaskThatAlreadyEndedIsNotMarkedRunning() {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        // Marked failed by the stale sweep while it waited for a worker
        service.markFailed(id, Map.of("error", "stale"));

        assertThat(service.markRunning(id)).isFalse();
        assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(GenerationTaskStatus.FAILED);
        assertThat(service.markRunning(UUID.randomUUID().toString())).isFalse();

        String queued = UUID.randomUUID().toString();
        service.create(queued, "alice", "create_app");
        assertThat(service.markRunning(queued)).isTrue();
    }

    @Test
    void aDeletedTaskNoLongerCountsAgainstTheQuota() {
        String id = UUID.randomUUID().toString();
        service.create(id, "carol", "create_app");
        assertThat(service.countTasksSince("carol", java.time.Instant.now().minusSeconds(3600))).isEqualTo(1);

        service.delete(id);

        assertThat(repository.findById(id)).isEmpty();
        assertThat(service.countTasksSince("carol", java.time.Instant.now().minusSeconds(3600))).isZero();
    }

    @Test
    void ownedTaskIsVisibleToItsOwnerOnly() {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        service.appendLog(id, "line");
        service.markRunning(id);

        GenerationTask task = service.findForUser(id, "alice").orElseThrow();
        assertThat(task.getStatus()).isEqualTo(GenerationTaskStatus.RUNNING);
        assertThat(task.getLog()).isEqualTo("line\n");
        assertThat(service.findForUser(id, "bob")).isEmpty();
        assertThat(service.findForUser(id, null)).isEmpty();
        assertThat(service.countActiveTasks("alice")).isEqualTo(1);

        service.markSucceeded(id, Map.of("pullRequestUrl", "https://github.com/o/r/pull/1"));
        task = service.findForUser(id, "alice").orElseThrow();
        assertThat(task.getStatus()).isEqualTo(GenerationTaskStatus.SUCCEEDED);
        assertThat(task.getResult()).contains("\"pullRequestUrl\":\"https://github.com/o/r/pull/1\"");
        assertThat(service.countActiveTasks("alice")).isZero();
        assertThat(service.countTasksSince("alice", Instant.now().minus(1, ChronoUnit.HOURS))).isEqualTo(1);
    }

    @Test
    void theWebsitePollingDoesNotReadAnMcpTask() {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        service.appendLog(id, "Cloning acme/shop");

        assertThat(service.readNewLogs(id)).isNull();
        // The read position did not move: get_task still returns the whole log to its owner
        GenerationTask task = service.findForUser(id, "alice").orElseThrow();
        assertThat(task.getLog()).isEqualTo("Cloning acme/shop\n");
        assertThat(task.getReadOffset()).isZero();
    }

    @Test
    void scheduledFlushWritesBufferedLines() {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        service.appendLog(id, "buffered");

        service.flushAll();
        assertThat(repository.findById(id).orElseThrow().getLog()).isEqualTo("buffered\n");
    }

    /**
     * Lines appended while flushes run must all be written once, in order: an append must never land in a buffer that
     * a flush already took.
     */
    @Test
    void noLogLineIsLostWhileFlushing() throws Exception {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        AtomicBoolean appending = new AtomicBoolean(true);
        ExecutorService flusher = Executors.newSingleThreadExecutor();
        try {
            Future<?> flushes = flusher.submit(() -> {
                while (appending.get()) {
                    service.flushAll();
                }
            });
            int lines = 3000;
            StringBuilder expected = new StringBuilder();
            for (int i = 0; i < lines; i++) {
                service.appendLog(id, "line " + i);
                expected.append("line ").append(i).append('\n');
            }
            appending.set(false);
            flushes.get(30, TimeUnit.SECONDS);

            assertThat(service.findForUser(id, "alice").orElseThrow().getLog()).isEqualTo(expected.toString());
        } finally {
            flusher.shutdownNow();
        }
    }

    /**
     * Appends, flushes, status changes and reads of one task from several threads: the per-task lock serializes the
     * writes, so none fails on the version check and every line is read exactly once, in order.
     */
    @Test
    void concurrentChangesToOneTaskAreSerialized() throws Exception {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", GenerationTaskService.WEBSITE_TOOL);
        int lines = 1000;
        AtomicBoolean appending = new AtomicBoolean(true);
        ExecutorService threads = Executors.newFixedThreadPool(3);
        try {
            Future<?> flushes = threads.submit(() -> {
                while (appending.get()) {
                    service.flushAll();
                }
            });
            CountDownLatch markedOnce = new CountDownLatch(1);
            Future<?> statusChanges = threads.submit(() -> {
                do {
                    try {
                        service.markRunning(id);
                    } finally {
                        markedOnce.countDown();
                    }
                } while (appending.get());
            });
            Future<String> reads = threads.submit(() -> {
                StringBuilder read = new StringBuilder();
                while (appending.get()) {
                    String text = service.readNewLogs(id);
                    if (text != null) {
                        read.append(text);
                    }
                }
                return read.toString();
            });
            StringBuilder expected = new StringBuilder();
            for (int i = 0; i < lines; i++) {
                service.appendLog(id, "line " + i);
                expected.append("line ").append(i).append('\n');
            }
            // The appends can end before the status thread got its first turn
            assertThat(markedOnce.await(30, TimeUnit.SECONDS)).isTrue();
            appending.set(false);
            flushes.get(30, TimeUnit.SECONDS);
            statusChanges.get(30, TimeUnit.SECONDS);
            String read = reads.get(30, TimeUnit.SECONDS);
            String rest = service.readNewLogs(id);

            assertThat(read + (rest == null ? "" : rest)).isEqualTo(expected.toString());
            assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(GenerationTaskStatus.RUNNING);
        } finally {
            // The workers loop on this flag and ignore the interruption of shutdownNow
            appending.set(false);
            threads.shutdownNow();
        }
    }

    @Test
    void oldTasksAreDeleted() {
        String oldId = UUID.randomUUID().toString();
        String recentId = UUID.randomUUID().toString();
        service.create(oldId, "alice", "create_app");
        service.create(recentId, "alice", "create_app");
        GenerationTask old = repository.findById(oldId).orElseThrow();
        old.setCreatedDate(Instant.now().minus(GenerationTaskService.RETENTION).minus(1, ChronoUnit.HOURS));
        repository.saveAndFlush(old);

        service.deleteOldTasks();

        assertThat(repository.findById(oldId)).isEmpty();
        assertThat(repository.findById(recentId)).isPresent();
    }

    @Test
    void websiteIdsLongerThanAUuidKeepTheirLogs() {
        // JdlResource builds its id from the JDL name and System.nanoTime(), CiCdResource from "ci-" and System.nanoTime()
        String applyJdlId = "jhipster-sample-application-" + System.nanoTime();
        String ciCdId = "ci-" + System.nanoTime();
        assertThat(applyJdlId.length()).isGreaterThan(36);

        logsService.addLog(applyJdlId, "JDL Model is going to be applied to org/project");
        logsService.addLog(ciCdId, "Running `jhipster ci-cd`");

        assertThat(logsService.getLogs(applyJdlId)).isEqualTo("JDL Model is going to be applied to org/project\n");
        assertThat(logsService.getLogs(ciCdId)).isEqualTo("Running `jhipster ci-cd`\n");
    }

    @Test
    void aLongTaskWhoseWorkerIsAliveKeepsCounting() {
        // It waited in the queue, then ran long: created long ago, but its heartbeat is fresh
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        service.markRunning(id);
        GenerationTask task = repository.findById(id).orElseThrow();
        task.setCreatedDate(Instant.now().minus(GenerationTaskService.STALE_AFTER).minus(1, ChronoUnit.HOURS));
        task.setHeartbeatDate(Instant.now());
        repository.saveAndFlush(task);

        assertThat(service.countActiveTasks("alice")).isEqualTo(1);
        service.markSucceeded(id, Map.of());
    }

    @Test
    void taskLeftRunningStopsCountingAndIsFailed() {
        // A task left running by a restart or a crash must not hold the user's quota
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        service.markRunning(id);
        GenerationTask task = repository.findById(id).orElseThrow();
        Instant longAgo = Instant.now().minus(GenerationTaskService.STALE_AFTER).minus(1, ChronoUnit.HOURS);
        task.setCreatedDate(longAgo);
        // Its worker is gone: the heartbeat stopped long ago
        task.setHeartbeatDate(longAgo);
        repository.saveAndFlush(task);

        assertThat(service.countActiveTasks("alice")).isZero();

        service.failStaleTasks();

        assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(GenerationTaskStatus.FAILED);
    }

    @Test
    void aLongRunWhoseWorkerIsAliveIsNotFailed() {
        String id = UUID.randomUUID().toString();
        service.create(id, "alice", "create_app");
        service.markRunning(id);
        GenerationTask task = repository.findById(id).orElseThrow();
        Instant longAgo = Instant.now().minus(GenerationTaskService.STALE_AFTER).minus(1, ChronoUnit.HOURS);
        task.setCreatedDate(longAgo);
        task.setHeartbeatDate(longAgo);
        repository.saveAndFlush(task);

        // The worker still runs it: the heartbeat moves on, and the sweep leaves it alone
        service.heartbeat();
        service.failStaleTasks();
        assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(GenerationTaskStatus.RUNNING);

        service.markSucceeded(id, Map.of("downloadUrl", "https://example.com/a.zip"));
        Instant beat = repository.findById(id).orElseThrow().getHeartbeatDate();
        service.heartbeat();
        assertThat(repository.findById(id).orElseThrow().getHeartbeatDate()).isEqualTo(beat);
        assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(GenerationTaskStatus.SUCCEEDED);
    }

    @Test
    void aWebsiteTaskFailedByTheSweepEndsItsPolling() {
        // The worker of a website flow disappeared: nothing writes "Generation failed", the sweep only sets the status
        String id = UUID.randomUUID().toString();
        logsService.addLog(id, "Creating `.yo-rc.json` file");
        assertThat(logsService.getLogs(id)).isEqualTo("Creating `.yo-rc.json` file\n");
        GenerationTask task = repository.findById(id).orElseThrow();
        task.setCreatedDate(Instant.now().minus(GenerationTaskService.STALE_AFTER).minus(1, ChronoUnit.HOURS));
        repository.saveAndFlush(task);

        service.failStaleTasks();

        // A poll after the sweep, with no pending line, gets the line the website stops on, once
        assertThat(logsService.getLogs(id)).isEqualTo(LogsService.GENERATION_FAILED + "\n");
        assertThat(logsService.getLogs(id)).isNull();
    }

    @Test
    void aSweptTaskStillReturnsItsLastLinesBeforeTheFailure() {
        String id = UUID.randomUUID().toString();
        logsService.addLog(id, "Installing");
        service.flush(id);
        GenerationTask task = repository.findById(id).orElseThrow();
        task.setCreatedDate(Instant.now().minus(GenerationTaskService.STALE_AFTER).minus(1, ChronoUnit.HOURS));
        repository.saveAndFlush(task);

        service.failStaleTasks();

        assertThat(logsService.getLogs(id)).isEqualTo("Installing\n");
        assertThat(logsService.getLogs(id)).isEqualTo(LogsService.GENERATION_FAILED + "\n");
    }

    @Test
    void aFinishedTaskGetsNoSecondLastLine() {
        String id = UUID.randomUUID().toString();
        logsService.addLog(id, "Pushing");
        logsService.addLog(id, LogsService.GENERATION_FINISHED);

        assertThat(logsService.getLogs(id)).isEqualTo("Pushing\n" + LogsService.GENERATION_FINISHED + "\n");
        assertThat(logsService.getLogs(id)).isNull();
    }
}
