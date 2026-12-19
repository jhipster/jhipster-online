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

import com.google.common.util.concurrent.Striped;
import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import io.github.jhipster.online.repository.GenerationTaskRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Persisted long-running tasks.
 *
 * <p>Generator output arrives line by line; lines are buffered in memory and written to the task row at most once a
 * second (and whenever the task changes status or is read), so a generation does not cost one database write per line.
 */
@Service
public class GenerationTaskService {

    private static final Logger LOG = LoggerFactory.getLogger(GenerationTaskService.class);

    /** Tasks are kept 7 days. */
    public static final Duration RETENTION = Duration.ofDays(7);

    /** Tool name of the website's flows, whose task rows are created on their first log line. */
    public static final String WEBSITE_TOOL = "website";

    private static final List<GenerationTaskStatus> ACTIVE = List.of(GenerationTaskStatus.QUEUED, GenerationTaskStatus.RUNNING);

    /**
     * A task still queued or running after this long was left behind by a crash or a restart: it no longer counts
     * against the user's quota, and it is marked as failed. This is the minimum: {@link #staleAfter()} is longer when
     * the configured queue wait and execution timeout allow a live task to run longer.
     */
    static final Duration STALE_AFTER = Duration.ofHours(1);

    /** Time added to the longest allowed queue wait and run before a task counts as left behind. */
    static final Duration STALE_MARGIN = Duration.ofMinutes(10);

    private final Duration staleAfter;

    /** The tasks this instance's workers run now, whose heartbeat {@link #heartbeat()} writes. */
    private final Set<String> live = ConcurrentHashMap.newKeySet();

    /**
     * Writes of one task's log that may fail in a row before its pending lines are dropped. A pending final status is
     * kept and retried until it is written.
     */
    static final int MAX_FLUSH_FAILURES = 5;

    /** How often, in failed writes (one a second), a final status still not written is logged again. */
    static final int FINISH_RETRY_LOG_EVERY = 600;

    private final Map<String, Integer> flushFailures = new ConcurrentHashMap<>();

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GenerationTaskRepository repository;

    private final TransactionTemplate transactionTemplate;

    private final Map<String, StringBuilder> pendingLogs = new ConcurrentHashMap<>();

    /**
     * Final status changes not written yet, because their write failed: retried with the pending log lines, so a task
     * whose last log line was written also gets its final status.
     */
    private final Map<String, Consumer<GenerationTask>> pendingFinishes = new ConcurrentHashMap<>();

    /**
     * Number of locks that serialize changes to tasks. A task always uses the same lock and no lock is removed while in
     * use; with this many, lazily created and weakly held, unrelated tasks seldom share one.
     */
    static final int LOCK_STRIPES = 1024;

    private final Striped<Lock> locks = Striped.lazyWeakLock(LOCK_STRIPES);

    public GenerationTaskService(
        GenerationTaskRepository repository,
        PlatformTransactionManager transactionManager,
        ApplicationProperties applicationProperties
    ) {
        this.repository = repository;
        this.staleAfter = staleAfter(applicationProperties.getJhipsterCmd());
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Creates a queued task owned by {@code userLogin}.
     */
    public GenerationTask create(String id, String userLogin, String tool) {
        return transactionTemplate.execute(status -> createInCurrentTransaction(id, userLogin, tool));
    }

    /**
     * Creates a queued task in the caller's transaction, on its connection: {@link RateLimitService#reserveTask} counts
     * the quotas and creates the task under one lock of the user row, without asking the pool for a second connection.
     */
    GenerationTask createInCurrentTransaction(String id, String userLogin, String tool) {
        return createInCurrentTransaction(id, userLogin, tool, null);
    }

    /** As {@link #createInCurrentTransaction(String, String, String)}, recording the scopes reading the task needs. */
    GenerationTask createInCurrentTransaction(String id, String userLogin, String tool, Set<String> requiredScopes) {
        GenerationTask task = new GenerationTask();
        task.setId(id);
        task.setUserLogin(userLogin);
        task.setTool(tool);
        task.setStatus(GenerationTaskStatus.QUEUED);
        if (requiredScopes != null && !requiredScopes.isEmpty()) {
            task.setRequiredScopes(String.join(" ", new TreeSet<>(requiredScopes)));
        }
        return repository.saveAndFlush(task);
    }

    /**
     * Appends one line to the task log. The write to the database is deferred.
     */
    public void appendLog(String id, String line) {
        // Appending inside compute is atomic with takePending's remove: a line never lands in a buffer already taken
        pendingLogs.compute(id, (key, buffer) -> (buffer == null ? new StringBuilder() : buffer).append(line).append('\n'));
    }

    /**
     * Marks the task running, unless it already ended.
     *
     * @return whether the task is running now: false when it is unknown or already ended, for instance marked failed
     *     by {@link #failStaleTasks} while it waited in a queue, so the caller must not run its work
     */
    public boolean markRunning(String id) {
        java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean();
        update(id, task -> {
            running.set(!task.getStatus().isFinished());
            if (running.get()) {
                task.setStatus(GenerationTaskStatus.RUNNING);
                task.setHeartbeatDate(Instant.now());
            }
        });
        if (running.get()) {
            // Its worker is alive: the heartbeat keeps the stale sweep away from it until it ends
            live.add(id);
        }
        return running.get();
    }

    /** Deletes a task that never started, so it does not count against its user's quota. */
    public void delete(String id) {
        Lock lock = locks.get(id);
        lock.lock();
        try {
            pendingLogs.remove(id);
            transactionTemplate.executeWithoutResult(status -> repository.deleteById(id));
        } finally {
            lock.unlock();
        }
    }

    public void markSucceeded(String id, Map<String, Object> result) {
        finish(id, GenerationTaskStatus.SUCCEEDED, result);
    }

    public void markFailed(String id, Map<String, Object> result) {
        finish(id, GenerationTaskStatus.FAILED, result);
    }

    public void markCancelled(String id) {
        finish(id, GenerationTaskStatus.CANCELLED, null);
    }

    private void finish(String id, GenerationTaskStatus status, Map<String, Object> result) {
        live.remove(id);
        Instant finishedDate = Instant.now();
        String resultJson = result != null && !result.isEmpty() ? JSON.writeValueAsString(result) : null;
        // Kept until written: if this write fails, the next flush writes the final status with the log lines
        pendingFinishes.put(id, task -> {
            task.setStatus(status);
            task.setFinishedDate(finishedDate);
            if (resultJson != null) {
                task.setResult(resultJson);
            }
        });
        update(id, task -> {});
    }

    /**
     * Returns the log written since the previous call for this task and moves the read position, or {@code null} when
     * there is nothing new. This is how the website polls a task, as it did with the former log cache.
     * <p>
     * Moving the read position is a write: a poll that returns new lines updates the task row (its offset and version),
     * under the same lock as the flushes. A poll with nothing new changes no column, so Hibernate issues no update. The
     * website polls every 500 ms while a generation runs, so this adds at most two small updates a second per open
     * generation.
     * <p>
     * A task that ended without writing "Generation finished" or "Generation failed" (marked failed by
     * {@link #failStaleTasks} because its worker disappeared) gets that line here, once the lines before it are read,
     * so the website stops polling.
     * <p>
     * Only website tasks are read here: an MCP task returns {@code null}.
     */
    public String readNewLogs(String id) {
        String[] text = new String[1];
        update(id, task -> {
            if (!WEBSITE_TOOL.equals(task.getTool())) {
                // An MCP task is read with get_task by its owner only; its id is in its download link, so the
                // website's polling, open to any signed-in user, must not return its log
                return;
            }
            String since = task.logSince(task.getReadOffset());
            if (since.isEmpty() && task.getStatus().isFinished() && !endsWithTerminalLine(task.getLog())) {
                // Ended without its last line, by the stale sweep for example: the website polls until it reads one
                task.appendLog(
                    (task.getStatus() == GenerationTaskStatus.SUCCEEDED ? LogsService.GENERATION_FINISHED : LogsService.GENERATION_FAILED) +
                        "\n"
                );
                since = task.logSince(task.getReadOffset());
            }
            task.setReadOffset(task.getLogLength());
            text[0] = since.isEmpty() ? null : since;
        });
        return text[0];
    }

    private static boolean endsWithTerminalLine(String log) {
        return log != null && (log.endsWith(LogsService.GENERATION_FINISHED + "\n") || log.endsWith(LogsService.GENERATION_FAILED + "\n"));
    }

    /**
     * Returns the task if {@code userLogin} owns it. Pending log lines are written first.
     */
    public Optional<GenerationTask> findForUser(String id, String userLogin) {
        if (userLogin == null) {
            return Optional.empty();
        }
        flush(id);
        return transactionTemplate.execute(status -> repository.findOneByIdAndUserLogin(id, userLogin));
    }

    /** Whether this task exists and is still queued or running. */
    public boolean isActive(String id) {
        return repository
            .findById(id)
            .map(task -> !task.getStatus().isFinished())
            .orElse(false);
    }

    public long countActiveTasks(String userLogin) {
        // The same freshness as the stale sweep, so a task counts until the sweep may fail it
        return repository.countLive(userLogin, ACTIVE, Instant.now().minus(staleAfter));
    }

    /** How long a task may stay queued or running before it counts as left behind: see {@link #STALE_AFTER}. */
    public Duration staleAfter() {
        return staleAfter;
    }

    static Duration staleAfter(ApplicationProperties.JhipsterCmd cmd) {
        Duration longestLiveTask = Duration.ofSeconds((long) cmd.getQueueTimeout() + cmd.getTimeout()).plus(STALE_MARGIN);
        return longestLiveTask.compareTo(STALE_AFTER) > 0 ? longestLiveTask : STALE_AFTER;
    }

    public long countTasksSince(String userLogin, Instant after) {
        return repository.countByUserLoginAndCreatedDateAfter(userLogin, after);
    }

    /**
     * Writes buffered log lines. Runs every second.
     */
    @Scheduled(fixedDelay = 1000)
    public void flushAll() {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>(pendingLogs.keySet());
        ids.addAll(pendingFinishes.keySet());
        for (String id : ids) {
            try {
                flush(id);
                flushFailures.remove(id);
            } catch (RuntimeException e) {
                int failures = flushFailures.merge(id, 1, Integer::sum);
                if (failures < MAX_FLUSH_FAILURES) {
                    LOG.warn("Unable to write the log of task {}", id, e);
                } else if (pendingFinishes.containsKey(id)) {
                    // The final status (a success with its pull request or repository URL) is never dropped: the log
                    // lines are, so that the retries stay small, and the status is written once the database answers
                    if (pendingLogs.remove(id) != null) {
                        LOG.error(
                            "Dropping the pending log of task {} after {} failed writes; still retrying its final status",
                            id,
                            failures,
                            e
                        );
                    } else if (failures % FINISH_RETRY_LOG_EVERY == 0) {
                        LOG.error("The final status of task {} is still not written after {} attempts; retrying", id, failures, e);
                    }
                } else {
                    LOG.error("Dropping the pending log of task {} after {} failed writes", id, failures, e);
                    pendingLogs.remove(id);
                    flushFailures.remove(id);
                }
            }
        }
    }

    /**
     * Marks tasks left queued or running for more than {@link #staleAfter()} as failed. Runs every 10 minutes.
     */
    @Scheduled(fixedDelay = 600_000, initialDelay = 60_000)
    public void failStaleTasks() {
        Instant now = Instant.now();
        Integer failed = transactionTemplate.execute(status ->
            repository.failStale(ACTIVE, GenerationTaskStatus.FAILED, now, now.minus(staleAfter))
        );
        if (failed != null && failed > 0) {
            LOG.warn("Marked {} generation tasks left queued or running for more than {} as failed", failed, staleAfter);
        }
    }

    /**
     * Writes the heartbeat of the tasks this instance's workers run, every minute: the stale sweep fails a task only
     * once its heartbeat is older than {@link #staleAfter()}, so a long run that is still alive is never failed under
     * its worker, and a run whose instance stopped is failed after {@link #staleAfter()}.
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void heartbeat() {
        if (live.isEmpty()) {
            return;
        }
        List<String> ids = List.copyOf(live);
        try {
            transactionTemplate.executeWithoutResult(status -> repository.heartbeat(ids, ACTIVE, Instant.now()));
        } catch (RuntimeException e) {
            LOG.warn("Could not write the heartbeat of {} generation tasks", ids.size(), e);
        }
    }

    /**
     * Deletes tasks older than {@link #RETENTION}. Runs every hour.
     */
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    public void deleteOldTasks() {
        Integer deleted = transactionTemplate.execute(status -> repository.deleteCreatedBefore(Instant.now().minus(RETENTION)));
        if (deleted != null && deleted > 0) {
            LOG.info("Deleted {} generation tasks older than {}", deleted, RETENTION);
        }
    }

    void flush(String id) {
        update(id, task -> {});
    }

    /**
     * Applies pending log lines and {@code change} to the task, creating the row for the website's flows when there
     * are lines to write. Does nothing for an unknown task without pending lines.
     * Changes to one task are serialized in this JVM; a concurrent write from another instance is retried.
     */
    private void update(String id, Consumer<GenerationTask> change) {
        Lock lock = locks.get(id);
        lock.lock();
        try {
            for (int attempt = 1; ; attempt++) {
                String pending = takePending(id);
                Consumer<GenerationTask> finishing = pendingFinishes.get(id);
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        Optional<GenerationTask> existing = repository.findById(id);
                        if (existing.isEmpty() && pending.isEmpty() && finishing == null) {
                            // Unknown task and nothing to write: never create a row from a read
                            return;
                        }
                        GenerationTask task = existing.orElseGet(() -> newWebsiteTask(id));
                        if (!pending.isEmpty()) {
                            task.appendLog(pending);
                        }
                        if (finishing != null) {
                            finishing.accept(task);
                        }
                        change.accept(task);
                        repository.saveAndFlush(task);
                    });
                    if (finishing != null) {
                        pendingFinishes.remove(id, finishing);
                    }
                    return;
                } catch (OptimisticLockingFailureException e) {
                    restorePending(id, pending);
                    if (attempt >= 3) {
                        throw e;
                    }
                } catch (RuntimeException e) {
                    restorePending(id, pending);
                    throw e;
                }
            }
        } finally {
            lock.unlock();
        }
    }

    private String takePending(String id) {
        StringBuilder buffer = pendingLogs.remove(id);
        return buffer == null ? "" : buffer.toString();
    }

    private void restorePending(String id, String pending) {
        if (pending.isEmpty()) {
            return;
        }
        pendingLogs.compute(id, (key, buffer) -> (buffer == null ? new StringBuilder() : buffer).insert(0, pending));
    }

    private static GenerationTask newWebsiteTask(String id) {
        GenerationTask task = new GenerationTask();
        task.setId(id);
        task.setTool(WEBSITE_TOOL);
        task.setStatus(GenerationTaskStatus.RUNNING);
        return task;
    }
}
