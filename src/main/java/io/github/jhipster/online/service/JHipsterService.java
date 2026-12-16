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

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.service.enums.CiCdTool;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class JHipsterService {

    public final Logger log = LoggerFactory.getLogger(JHipsterService.class);

    private static final String SKIP_CHECKS = "--skip-checks";

    private static final String SKIP_INSTALL = "--skip-install";

    private static final String SKIP_CACHE = "--skip-cache";

    private static final String SKIP_GIT = "--skip-git";

    private static final String FORCE = "--force";

    // Blueprints are npm packages executed during generation. JHipster Online never generates with a
    // blueprint, so they are disabled to prevent a submitted configuration from running arbitrary code.
    private static final String DISABLE_BLUEPRINTS = "--disable-blueprints";

    /**
     * Options passed to every generator-jhipster command, unless a specific command does not accept one of them.
     */
    private static final List<String> DEFAULT_OPTIONS = List.of(SKIP_CHECKS, SKIP_INSTALL, SKIP_CACHE, SKIP_GIT, DISABLE_BLUEPRINTS, FORCE);

    /**
     * Node.js permission model flags (https://nodejs.org/api/permissions.html).
     *
     * <p>generator-jhipster is run with {@code node --permission}: the Node.js process can only read the
     * generator installation and the generation directory, and only write inside the generation directory.
     * This is defense in depth, not a sandbox: generator-jhipster needs {@code --allow-child-process}
     * (it spawns {@code git} even with {@code --skip-git}), {@code --allow-worker} and {@code --allow-addons}
     * (a native addon through {@code unrs-resolver}), and the permission model confines neither non-Node
     * child processes nor native addons.
     */
    private static final String NODE_PERMISSION = "--permission";
    // Heap cap of a generator process, so that one generation cannot take all the instance's memory.
    private static final String NODE_MAX_HEAP = "--max-old-space-size=";

    /** How often the processes started by the generator are recorded, so a stop reaches those it leaves behind. */
    private static final long PROCESS_TRACKING_INTERVAL_MS = 100;

    /** How long a stop waits for the killed processes to end. */
    private static final long STOP_WAIT_SECONDS = 5;

    /**
     * Environment variable that marks every process of one run: children inherit it, so a stop finds those that were
     * reparented before the tracker saw them (on Linux, through {@code /proc}).
     */
    static final String RUN_MARKER = "JHIPSTER_ONLINE_RUN";
    private static final String NODE_ALLOW_FS_READ = "--allow-fs-read=";
    private static final String NODE_ALLOW_FS_WRITE = "--allow-fs-write=";
    private static final List<String> NODE_EXTRA_PERMISSIONS = List.of("--allow-child-process", "--allow-worker", "--allow-addons");

    private static final String INSTALL_PATH = "--install-path";

    private static final String JHIPSTER_CLI_SCRIPT = "cli/jhipster.cjs";

    /**
     * Name of the per-generation temporary directory, created inside the generation directory and handed to the
     * generator through the environment variables read by Node.js {@code os.tmpdir()}. generator-jhipster writes
     * there (for instance to generate the KeyStore with {@code keytool}), so it is the only temporary location the
     * confined process can use. It lives inside the generation directory, which is already readable and writable,
     * because the Node.js permission model (v24) denies a path once a sibling sharing its prefix is also allowed:
     * granting both {@code /tmp/wd} and {@code /tmp/wd-tmp} makes {@code /tmp/wd} inaccessible. It is deleted
     * before the generation directory is zipped or pushed.
     */
    private static final String TEMPORARY_DIR_NAME = ".jhipster-online-tmp";
    private static final List<String> TEMPORARY_DIR_VARIABLES = List.of("TMPDIR", "TMP", "TEMP");

    private final LogsService logsService;

    private final Executor taskExecutor;

    private final String jhipsterCommand;

    private final String nodeCommand;

    private volatile Path installPath;

    private final Integer timeout;

    private final GeneratorQueue generatorQueue;

    private final int maxHeapMb;

    public JHipsterService(LogsService logsService, ApplicationProperties applicationProperties, Executor taskExecutor) {
        this(logsService, applicationProperties, taskExecutor, new GeneratorQueue(applicationProperties.getJhipsterCmd()));
    }

    @Autowired
    public JHipsterService(
        LogsService logsService,
        ApplicationProperties applicationProperties,
        Executor taskExecutor,
        GeneratorQueue generatorQueue
    ) {
        this.logsService = logsService;
        this.taskExecutor = taskExecutor;
        this.generatorQueue = generatorQueue;
        this.maxHeapMb = applicationProperties.getJhipsterCmd().getMaxHeapMb();

        jhipsterCommand = applicationProperties.getJhipsterCmd().getCmd();
        nodeCommand = applicationProperties.getJhipsterCmd().getNodeCmd();
        timeout = applicationProperties.getJhipsterCmd().getTimeout();

        log.info("JHipster service will be using \"{}\" to run generator-jhipster with \"{} --permission\".", jhipsterCommand, nodeCommand);
    }

    public void generateApplication(String generationId, File workingDir) throws IOException {
        this.generateApplication(generationId, workingDir, Long.MAX_VALUE);
    }

    /**
     * Generates the application, waiting at most {@code queueWaitSeconds} for a free generator (and never more than
     * the queue timeout).
     *
     * @throws GeneratorQueue.GeneratorBusyException when no generator is free in time.
     */
    public void generateApplication(String generationId, File workingDir, long queueWaitSeconds) throws IOException {
        this.logsService.addLog(generationId, "Running JHipster");
        this.runJHipster(generationId, workingDir, queueWaitSeconds, DEFAULT_OPTIONS);
    }

    /**
     * Generates applications from {@code jdlFile} in an empty folder. Deployment blocks are ignored, so a JDL
     * cannot make the generator write deployment folders.
     */
    public void generateFromJdl(String generationId, File workingDir, String jdlFile) throws IOException {
        this.logsService.addLog(generationId, "Running `jhipster jdl " + jdlFile + "`");
        this.runJHipster(generationId, workingDir, Long.MAX_VALUE, DEFAULT_OPTIONS, "jdl", jdlFile, "--ignore-deployments");
    }

    public void runImportJdl(String generationId, File workingDir, String jdlFileName) throws IOException {
        this.logsService.addLog(generationId, "Running `jhipster import-jdl`");
        this.runJHipster(generationId, workingDir, Long.MAX_VALUE, DEFAULT_OPTIONS, "import-jdl", jdlFileName + ".jh");
    }

    public void addCiCd(String generationId, File workingDir, CiCdTool ciCdTool) throws IOException {
        if (ciCdTool == null) {
            this.logsService.addLog(generationId, "Continuous Integration system not supported, aborting");
            throw new IllegalArgumentException("Invalid Continuous Integration system");
        }
        this.logsService.addLog(generationId, "Running `jhipster ci-cd " + ciCdTool.command() + "`");
        // The ci-cd command does not accept --skip-git. JHipster 9 takes the provider as an argument
        // (--autoconfigure-<tool> is gone), and --defaults skips the optional integrations it would ask about.
        List<String> options = DEFAULT_OPTIONS.stream()
            .filter(option -> !SKIP_GIT.equals(option))
            .collect(Collectors.toList());
        this.runJHipster(generationId, workingDir, Long.MAX_VALUE, options, "ci-cd", ciCdTool.command(), "--defaults");
    }

    /** The outcome of {@link #runCaptured}: the exit code (-1 on timeout) and the output, stdout and stderr merged. */
    public record CapturedRun(int exitCode, boolean timedOut, String output) {}

    /**
     * Runs a short generator-jhipster command under {@code node --permission} and returns its output,
     * for answers given synchronously (JDL validation, option descriptions). Unlike generations, the
     * output goes to the caller, not to the generation logs, and stderr is kept because that is where
     * the generator prints its errors.
     *
     * @param queueWaitSeconds how long to wait for a free generator before failing with "busy"
     * @param timeoutSeconds how long the process may run
     * @param maxOutputChars output beyond this size is dropped from the start, keeping the end
     */
    public CapturedRun runCaptured(File workingDir, long queueWaitSeconds, long timeoutSeconds, int maxOutputChars, String... args)
        throws IOException {
        Path temporaryDir = temporaryDirectory(workingDir);
        try {
            List<String> command = jhipsterCommand(workingDir);
            command.addAll(Arrays.asList(args));
            try (GeneratorQueue.Permit permit = generatorQueue.acquire(ahead -> {}, queueWaitSeconds)) {
                ProcessBuilder processBuilder = new ProcessBuilder().directory(workingDir).command(command).redirectErrorStream(true);
                TEMPORARY_DIR_VARIABLES.forEach(variable -> processBuilder.environment().put(variable, temporaryDir.toString()));
                processBuilder.environment().putIfAbsent("NODE_OPTIONS", NODE_MAX_HEAP + maxHeapMb);
                processBuilder.environment().put("CI", "true");
                String marker = mark(processBuilder);
                Process process = processBuilder.start();
                process.getOutputStream().close();
                ProcessTracker tracker = new ProcessTracker(process, "generator-processes-captured");
                StringBuilder output = new StringBuilder();
                Thread reader = Thread.ofVirtual().start(() -> {
                    try (
                        BufferedReader input = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))
                    ) {
                        char[] buffer = new char[8192];
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            synchronized (output) {
                                output.append(buffer, 0, read);
                                if (output.length() > maxOutputChars * 2) {
                                    output.delete(0, output.length() - maxOutputChars);
                                }
                            }
                        }
                    } catch (IOException e) {
                        log.debug("Generator output closed", e);
                    }
                });
                boolean finished;
                try {
                    finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
                    tracker.close();
                    if (!finished) {
                        // The generator starts its own processes (git, keytool): stop them too.
                        stop(process, tracker.started, marker);
                    }
                    reader.join(Duration.ofSeconds(5));
                } catch (InterruptedException e) {
                    tracker.close();
                    stop(process, tracker.started, marker);
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while running the generator", e);
                }
                String text;
                synchronized (output) {
                    text = output.length() > maxOutputChars ? output.substring(output.length() - maxOutputChars) : output.toString();
                }
                return new CapturedRun(finished ? process.exitValue() : -1, !finished, text);
            }
        } finally {
            FileUtils.deleteDirectory(temporaryDir.toFile());
        }
    }

    /**
     * Runs a generator-jhipster command under {@code node --permission}: {@code jhipster <args> <options>}.
     */
    private void runJHipster(String generationId, File workingDir, long queueWaitSeconds, List<String> options, String... args)
        throws IOException {
        Path temporaryDir = temporaryDirectory(workingDir);
        try {
            List<String> command = jhipsterCommand(workingDir);
            command.addAll(Arrays.asList(args));
            command.addAll(options);
            Map<String, String> environment = TEMPORARY_DIR_VARIABLES.stream().collect(
                Collectors.toMap(variable -> variable, variable -> temporaryDir.toString())
            );
            try (
                GeneratorQueue.Permit permit = generatorQueue.acquire(
                    ahead -> this.logsService.addLog(generationId, "Waiting for a free generator (" + ahead + " in the queue)"),
                    queueWaitSeconds
                )
            ) {
                this.runProcess(generationId, workingDir, environment, command.toArray(new String[0]));
            }
        } finally {
            FileUtils.deleteDirectory(temporaryDir.toFile());
        }
    }

    /**
     * Creates, if needed, the temporary directory of a generation and returns its real path.
     */
    private static Path temporaryDirectory(File workingDir) throws IOException {
        Path temporaryDir = workingDir.toPath().toRealPath().resolve(TEMPORARY_DIR_NAME);
        FileUtils.forceMkdir(temporaryDir.toFile());
        return temporaryDir;
    }

    /**
     * Builds the {@code node --permission ... jhipster.cjs} command used to run generator-jhipster
     * confined to the generator installation and to {@code workingDir}.
     */
    List<String> jhipsterCommand(File workingDir) throws IOException {
        Path installPath = installPath();
        Path script = installPath.resolve(JHIPSTER_CLI_SCRIPT);
        Path generatorRoot = findPackageRoot(installPath);
        Path generationDir = workingDir.toPath().toRealPath();
        Path globalYoRc = Paths.get(System.getProperty("user.home"), ".yo-rc-global.json");

        List<String> command = new ArrayList<>();
        command.add(nodeCommand);
        command.add(NODE_MAX_HEAP + maxHeapMb);
        command.add(NODE_PERMISSION);
        command.add(NODE_ALLOW_FS_READ + generatorRoot);
        command.add(NODE_ALLOW_FS_READ + globalYoRc);
        command.add(NODE_ALLOW_FS_READ + generationDir);
        command.add(NODE_ALLOW_FS_WRITE + generationDir);
        command.addAll(NODE_EXTRA_PERMISSIONS);
        command.add(script.toString());
        return command;
    }

    /**
     * Returns the generator-jhipster install path ({@code <package>/dist}), resolved once with
     * {@code jhipster --install-path} and cached for the lifetime of the service.
     */
    Path installPath() throws IOException {
        Path path = installPath;
        if (path == null) {
            synchronized (this) {
                path = installPath;
                if (path == null) {
                    path = resolveInstallPath();
                    installPath = path;
                }
            }
        }
        return path;
    }

    private Path resolveInstallPath() throws IOException {
        String output;
        int exitValue;
        Process process = new ProcessBuilder(jhipsterCommand, INSTALL_PATH).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        process.getOutputStream().close();
        // The read has the same deadline as the process: a probe that stalls with its output open must not hold this
        // lock, and the callers waiting on it, past the timeout
        java.util.concurrent.CompletableFuture<String> read = new java.util.concurrent.CompletableFuture<>();
        Thread.ofVirtual()
            .name("generator-install-path")
            .start(() -> {
                try {
                    read.complete(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException e) {
                    read.completeExceptionally(e);
                }
            });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
        try {
            if (!process.waitFor(remainingNanos(deadline), TimeUnit.NANOSECONDS)) {
                throw new java.util.concurrent.TimeoutException();
            }
            output = read.get(remainingNanos(deadline), TimeUnit.NANOSECONDS);
            exitValue = process.exitValue();
        } catch (java.util.concurrent.TimeoutException e) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            throw new IOException("Timeout while running \"" + jhipsterCommand + " " + INSTALL_PATH + "\"", e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IOException("Could not read the output of \"" + jhipsterCommand + " " + INSTALL_PATH + "\"", e.getCause());
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while running \"" + jhipsterCommand + " " + INSTALL_PATH + "\"", e);
        }
        if (exitValue != 0) {
            throw new IOException("\"" + jhipsterCommand + " " + INSTALL_PATH + "\" failed with exit code " + exitValue + ": " + output);
        }
        // The path is printed on the last line, after the JHipster banner.
        String lastLine = output
            .lines()
            .map(String::trim)
            .filter(line -> !line.isEmpty())
            .reduce((first, second) -> second)
            .orElse("");
        Path path = Paths.get(lastLine);
        if (!path.isAbsolute() || !Files.isRegularFile(path.resolve(JHIPSTER_CLI_SCRIPT))) {
            throw new IOException(
                "\"" + jhipsterCommand + " " + INSTALL_PATH + "\" did not return a generator-jhipster install path: " + output
            );
        }
        Path realPath = path.toRealPath();
        log.info("generator-jhipster install path resolved to \"{}\"", realPath);
        return realPath;
    }

    /**
     * Finds the root of the npm package containing {@code installPath}: the nearest directory, starting
     * from it, holding both a {@code package.json} and a {@code node_modules} directory, so the generator
     * dependencies are readable.
     */
    private static Path findPackageRoot(Path installPath) throws IOException {
        Path packageJsonOnly = null;
        for (Path dir = installPath; dir != null; dir = dir.getParent()) {
            if (Files.exists(dir.resolve("package.json"))) {
                if (Files.isDirectory(dir.resolve("node_modules"))) {
                    return dir;
                }
                if (packageJsonOnly == null) {
                    packageJsonOnly = dir;
                }
            }
        }
        if (packageJsonOnly != null) {
            return packageJsonOnly;
        }
        throw new IOException("Unable to find the generator-jhipster package containing \"" + installPath + "\"");
    }

    void runProcess(String generationId, File workingDir, String... command) throws IOException {
        this.runProcess(generationId, workingDir, Map.of(), command);
    }

    void runProcess(String generationId, File workingDir, Map<String, String> environment, String... command) throws IOException {
        log.info("Running command: \"{}\" in directory:  \"{}\"", command, workingDir);
        ProcessBuilder processBuilder =
            new ProcessBuilder()
                .directory(workingDir)
                .command(command)
                // The generator prints its errors on stderr: keep them in the log.
                .redirectErrorStream(true);
        processBuilder.environment().putAll(environment);
        // The heap flag on the command line only covers the main node process; this covers the ones it starts.
        processBuilder.environment().putIfAbsent("NODE_OPTIONS", NODE_MAX_HEAP + maxHeapMb);
        // Node.js repeats a warning about each permission flag in every process: noise in the user's log.
        processBuilder.environment().putIfAbsent("NODE_NO_WARNINGS", "1");
        // A generator that asks a question fails at once instead of waiting for the timeout.
        processBuilder.environment().put("CI", "true");
        String marker = mark(processBuilder);
        Process p = processBuilder.start();
        p.getOutputStream().close();
        ProcessTracker tracker = new ProcessTracker(p, "generator-processes-" + generationId);
        java.util.Set<ProcessHandle> started = tracker.started;

        // One deadline for the process and for reading its output: a child that outlives node and keeps stdout open
        // would otherwise block the read, and the queue slot, after node has exited.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
        java.util.concurrent.atomic.AtomicBoolean stopped = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<IOException> readFailure = new java.util.concurrent.atomic.AtomicReference<>();
        // Its own thread, not the shared async executor, so that it never waits in a queue behind other jobs
        Thread reader = Thread.ofVirtual()
            .name("generator-output-" + generationId)
            .start(() -> {
                try (BufferedReader input = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = input.readLine()) != null) {
                        if (!stopped.get()) {
                            log.debug(line);
                            this.logsService.addLog(generationId, line);
                        }
                    }
                } catch (IOException e) {
                    if (!stopped.get()) {
                        readFailure.set(e);
                    }
                }
            });

        boolean finished;
        try {
            finished = p.waitFor(remainingNanos(deadline), TimeUnit.NANOSECONDS);
            // Only a process that has exited is drained: its last lines are still being read
            finished = finished && reader.join(java.time.Duration.ofNanos(remainingNanos(deadline)));
        } catch (InterruptedException e) {
            stopped.set(true);
            stop(p, started, marker);
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while running the generator", e);
        } finally {
            tracker.close();
        }
        if (!finished) {
            // The reader is left to end on its own once the output closes; it no longer writes to the log
            stopped.set(true);
            stop(p, started, marker);
            throw new IOException("The generator took longer than " + timeout + " seconds and was stopped");
        }
        if (readFailure.get() != null) {
            throw readFailure.get();
        }
        int exitCode = p.exitValue();
        if (exitCode != 0) {
            throw new IOException("The generator failed with exit code " + exitCode);
        }
    }

    private static long remainingNanos(long deadline) {
        return Math.max(0, deadline - System.nanoTime());
    }

    /** Gives the generator's environment a marker of its own, which every process it starts inherits. */
    private static String mark(ProcessBuilder processBuilder) {
        String marker = RUN_MARKER + "=" + java.util.UUID.randomUUID();
        processBuilder.environment().put(RUN_MARKER, marker.substring(RUN_MARKER.length() + 1));
        return marker;
    }

    /**
     * Records the processes a generator starts. descendants() only sees the processes still attached to node: a child
     * left behind when its parent exits is reparented and no longer listed. Recording them while they are attached lets
     * a stop reach them all.
     */
    private static final class ProcessTracker {

        final java.util.Set<ProcessHandle> started = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final java.util.concurrent.atomic.AtomicBoolean tracking = new java.util.concurrent.atomic.AtomicBoolean(true);
        private final Thread thread;

        ProcessTracker(Process process, String name) {
            thread = Thread.ofVirtual()
                .name(name)
                .start(() -> {
                    while (tracking.get()) {
                        process.descendants().forEach(started::add);
                        try {
                            Thread.sleep(PROCESS_TRACKING_INTERVAL_MS);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                });
        }

        void close() {
            tracking.set(false);
            thread.interrupt();
        }
    }

    /**
     * Kills the generator and every process it started, including those reparented after their parent exited, and
     * waits a little for them to end, so the queue slot is freed once they are gone.
     */
    private void stop(Process p, java.util.Set<ProcessHandle> started, String marker) {
        java.util.Set<ProcessHandle> all = new java.util.LinkedHashSet<>(started);
        p.descendants().forEach(all::add);
        all.addAll(markedProcesses(marker));
        for (ProcessHandle handle : java.util.List.copyOf(all)) {
            handle.descendants().forEach(all::add);
        }
        all.forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(STOP_WAIT_SECONDS);
        for (ProcessHandle handle : all) {
            try {
                handle.onExit().get(remainingNanos(deadline), TimeUnit.NANOSECONDS);
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                log.warn("Generator process {} did not end after it was killed", handle.pid());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * The processes whose environment holds {@code marker} ({@code NAME=value}), read from {@code /proc}: empty where
     * there is no {@code /proc}, or for a process whose environment cannot be read.
     */
    static java.util.Set<ProcessHandle> markedProcesses(String marker) {
        Path proc = Paths.get("/proc");
        if (!Files.isDirectory(proc)) {
            return java.util.Set.of();
        }
        byte[] needle = (marker + "\0").getBytes(StandardCharsets.UTF_8);
        long self = ProcessHandle.current().pid();
        java.util.Set<ProcessHandle> found = new java.util.LinkedHashSet<>();
        try (java.nio.file.DirectoryStream<Path> entries = Files.newDirectoryStream(proc, "[0-9]*")) {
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
