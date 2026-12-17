/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 * <p>
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.jhipster.online.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every process started for one generator run, so that a stop reaches them all, including those left behind when
 * their parent exits. {@code descendants()} only lists the processes still attached to the generator: a child whose
 * parent exits is reparented and no longer listed. So they are recorded while they are attached, and each process of
 * the run carries an environment variable that a stop looks for (on Linux, through {@code /proc}).
 */
final class GeneratorProcesses implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(GeneratorProcesses.class);

    /**
     * Environment variable that marks every process of one run: children inherit it, so a stop finds those that were
     * reparented before the tracker saw them.
     */
    static final String RUN_MARKER = "JHIPSTER_ONLINE_RUN";

    /** How often the processes started by the generator are recorded, so a stop reaches those it leaves behind. */
    private static final long TRACKING_INTERVAL_MS = 100;

    /** How long a stop waits for the killed processes to end. */
    private static final long STOP_WAIT_SECONDS = 5;

    /** How many times a stop looks for the processes of the run, in case one started a child before it was killed. */
    private static final int STOP_PASSES = 5;

    private final Process process;

    private final String marker;

    private final Set<ProcessHandle> started = ConcurrentHashMap.newKeySet();

    private final AtomicBoolean tracking = new AtomicBoolean(true);

    private final Thread tracker;

    private GeneratorProcesses(Process process, String marker, String name) {
        this.process = process;
        this.marker = marker;
        this.tracker = Thread.ofVirtual()
            .name("generator-processes-" + name)
            .start(() -> {
                while (tracking.get()) {
                    process.descendants().forEach(started::add);
                    try {
                        Thread.sleep(TRACKING_INTERVAL_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
    }

    /** Marks the processes of the run, starts it, closes its stdin and starts recording the processes it starts. */
    static GeneratorProcesses start(ProcessBuilder processBuilder, String name) throws IOException {
        String value = UUID.randomUUID().toString();
        processBuilder.environment().put(RUN_MARKER, value);
        Process process = processBuilder.start();
        process.getOutputStream().close();
        return new GeneratorProcesses(process, RUN_MARKER + "=" + value, name);
    }

    Process process() {
        return process;
    }

    /**
     * Kills the generator and every process it started, including those reparented after their parent exited, and
     * waits a little for them to end, so the queue slot is freed once they are gone. Also used once the generator has
     * exited, to stop what it left running.
     * <p>
     * The generator is killed first, so it starts nothing more. A process found alive may still start a child before
     * it is killed, so the search runs again until a pass finds no live process of the run that was not killed yet
     * (at most {@value #STOP_PASSES} passes).
     */
    void stop() {
        // Its children are listed before it is killed: once it exits they are reparented, and without /proc only this
        // snapshot (or the tracker, which samples every 100 ms) still knows them
        Set<ProcessHandle> attached = runProcesses();
        process.destroyForcibly();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(STOP_WAIT_SECONDS);
        Set<ProcessHandle> killed = new LinkedHashSet<>();
        for (int pass = 0; pass < STOP_PASSES; pass++) {
            Set<ProcessHandle> alive = runProcesses();
            if (pass == 0) {
                attached.stream().filter(ProcessHandle::isAlive).forEach(alive::add);
            }
            // A killed process may be listed until it is reaped: only those not killed yet count
            alive.removeAll(killed);
            if (alive.isEmpty()) {
                break;
            }
            alive.forEach(ProcessHandle::destroyForcibly);
            killed.addAll(alive);
        }
        // The generator is not one of its own descendants: without /proc, nothing else waits for it
        killed.add(process.toHandle());
        for (ProcessHandle handle : killed) {
            try {
                handle.onExit().get(remainingNanos(deadline), TimeUnit.NANOSECONDS);
            } catch (ExecutionException | TimeoutException e) {
                log.warn("Generator process {} did not end after it was killed", handle.pid());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** The live processes of the run, the generator aside: those recorded, those still attached, and those marked. */
    private Set<ProcessHandle> runProcesses() {
        Set<ProcessHandle> all = new LinkedHashSet<>(started);
        process.descendants().forEach(all::add);
        all.addAll(markedProcesses(marker));
        for (ProcessHandle handle : List.copyOf(all)) {
            handle.descendants().forEach(all::add);
        }
        all.remove(process.toHandle());
        all.removeIf(handle -> !handle.isAlive());
        return all;
    }

    /** Stops recording the processes; does not stop them. */
    @Override
    public void close() {
        tracking.set(false);
        tracker.interrupt();
    }

    static long remainingNanos(long deadline) {
        return Math.max(0, deadline - System.nanoTime());
    }

    /**
     * The processes whose environment holds {@code marker} ({@code NAME=value}), read from {@code /proc}: empty where
     * there is no {@code /proc}, or for a process whose environment cannot be read.
     */
    static Set<ProcessHandle> markedProcesses(String marker) {
        Path proc = Paths.get("/proc");
        if (!Files.isDirectory(proc)) {
            return Set.of();
        }
        byte[] needle = (marker + "\0").getBytes(StandardCharsets.UTF_8);
        long self = ProcessHandle.current().pid();
        Set<ProcessHandle> found = new LinkedHashSet<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path entry : entries) {
                try {
                    long pid = Long.parseLong(entry.getFileName().toString());
                    if (pid != self && contains(Files.readAllBytes(entry.resolve("environ")), needle)) {
                        ProcessHandle.of(pid).ifPresent(found::add);
                    }
                } catch (IOException | RuntimeException e) {
                    // Gone meanwhile, or not ours to read
                }
            }
        } catch (IOException e) {
            // No /proc listing: the tracked processes are all a stop can reach
        }
        return found;
    }

    /** Whether {@code needle} starts {@code environ} or follows one of its NUL separators. */
    private static boolean contains(byte[] environ, byte[] needle) {
        outer: for (int start = 0; start + needle.length <= environ.length; start++) {
            if (start > 0 && environ[start - 1] != 0) {
                continue;
            }
            for (int i = 0; i < needle.length; i++) {
                if (environ[start + i] != needle[i]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
