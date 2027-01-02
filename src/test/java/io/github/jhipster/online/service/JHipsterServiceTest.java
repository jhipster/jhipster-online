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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willDoNothing;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.service.enums.CiCdTool;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith({ SpringExtension.class, MockitoExtension.class })
@MockitoSettings(strictness = Strictness.LENIENT)
@EnableConfigurationProperties(value = ApplicationProperties.class)
@TestPropertySource("classpath:config/application.yml")
class JHipsterServiceTest {

    @Mock
    private LogsService logsService;

    @Autowired
    private ApplicationProperties applicationProperties;

    @Mock
    private Executor taskExecutor;

    private JHipsterService jHipsterService;

    private JHipsterService jHipsterServiceSpy;

    @TempDir
    private Path generatorDir;

    private Path jhipsterScript;

    @BeforeEach
    void shouldConstructJHipsterService() throws IOException {
        applicationProperties.getJhipsterCmd().setCmd(createFakeJHipsterInstallation().toString());

        jHipsterService = new JHipsterService(logsService, applicationProperties, taskExecutor);
        jHipsterServiceSpy = spy(jHipsterService);
    }

    /**
     * Mimics an installation of generator-jhipster: a package with a nested {@code dist/package.json}, a
     * {@code node_modules} directory, and a {@code jhipster} command printing the banner and the install
     * path ({@code dist}), as {@code jhipster --install-path} does. Each invocation is recorded in
     * {@code invocations.log}.
     */
    private Path createFakeJHipsterInstallation() throws IOException {
        Path packageRoot = generatorDir.resolve("generator-jhipster");
        Files.createDirectories(packageRoot.resolve("node_modules"));
        Files.createDirectories(packageRoot.resolve("dist/cli"));
        Files.writeString(packageRoot.resolve("package.json"), "{}");
        Files.writeString(packageRoot.resolve("dist/package.json"), "{}");
        jhipsterScript = Files.writeString(packageRoot.resolve("dist/cli/jhipster.cjs"), "");
        return createFakeJHipsterCommand("echo 'Welcome to JHipster v9.3.0'; echo; echo '" + packageRoot.resolve("dist") + "'");
    }

    private Path createFakeJHipsterCommand(String body) throws IOException {
        Path command = generatorDir.resolve("bin/jhipster");
        Files.createDirectories(command.getParent());
        Files.writeString(command, "#!/bin/sh\necho invoked >> '" + generatorDir.resolve("invocations.log") + "'\n" + body + "\n");
        command.toFile().setExecutable(true);
        return command;
    }

    private long fakeJHipsterInvocations() throws IOException {
        Path log = generatorDir.resolve("invocations.log");
        return Files.exists(log) ? Files.lines(log).count() : 0;
    }

    private Path temporaryDirectory(Path workingDir) throws IOException {
        return workingDir.toRealPath().resolve(".jhipster-online-tmp");
    }

    private Map<String, String> temporaryDirectoryEnvironment(Path workingDir) throws IOException {
        String temporaryDir = temporaryDirectory(workingDir).toString();
        return Map.of("TMPDIR", temporaryDir, "TMP", temporaryDir, "TEMP", temporaryDir, "HOME", temporaryDir, "USERPROFILE", temporaryDir);
    }

    private String[] expectedJHipsterCommand(Path workingDir, String... args) throws IOException {
        Path generationDir = workingDir.toRealPath();
        List<String> command = new ArrayList<>(
            List.of(
                applicationProperties.getJhipsterCmd().getNodeCmd(),
                "--max-old-space-size=" + applicationProperties.getJhipsterCmd().getMaxHeapMb(),
                "--permission",
                "--allow-fs-read=" + generatorDir.resolve("generator-jhipster").toRealPath(),
                "--allow-fs-read=" + generationDir,
                "--allow-fs-write=" + generationDir,
                "--allow-child-process",
                "--allow-worker",
                "--allow-addons",
                jhipsterScript.toRealPath().toString()
            )
        );
        command.addAll(List.of(args));
        return command.toArray(new String[0]);
    }

    @Test
    void shouldRunProcess(@TempDir Path tempDir) throws IOException {
        String generationId = "generation-id";

        jHipsterService.runProcess(generationId, tempDir.toFile(), "echo", "hello from the process");

        verify(logsService).addLog(generationId, "hello from the process");
    }

    @Test
    void shouldFailOnANonZeroExitAndKeepStderr(@TempDir Path tempDir) {
        String generationId = "generation-id";

        assertThatThrownBy(() -> jHipsterService.runProcess(generationId, tempDir.toFile(), "sh", "-c", "echo broken >&2; exit 3"))
            .isInstanceOf(IOException.class)
            .hasMessageContaining("exit code 3");
        verify(logsService).addLog(generationId, "broken");
    }

    @Test
    void shouldCloseStdinSoThatAPromptFailsAtOnce(@TempDir Path tempDir) throws IOException {
        String generationId = "generation-id";

        jHipsterService.runProcess(generationId, tempDir.toFile(), "sh", "-c", "read answer; echo \"read: [$answer]\"");

        verify(logsService).addLog(generationId, "read: []");
    }

    @Test
    void aChildLeftBehindIsFoundByTheRunMarker(@TempDir Path tempDir) throws Exception {
        // The parent exits at once, before any tracker could list its child: the child keeps the run's marker
        assumeTrue(Files.isDirectory(Path.of("/proc")), "needs /proc");
        String marker = GeneratorProcesses.RUN_MARKER + "=" + java.util.UUID.randomUUID();
        ProcessBuilder builder = new ProcessBuilder("sh", "-c", "sleep 20 >/dev/null 2>&1 & echo $!").directory(tempDir.toFile());
        builder.environment().put(GeneratorProcesses.RUN_MARKER, marker.substring(GeneratorProcesses.RUN_MARKER.length() + 1));
        Process parent = builder.start();
        long child = Long.parseLong(new String(parent.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip());
        parent.waitFor();
        try {
            assertThat(GeneratorProcesses.markedProcesses(marker)).extracting(ProcessHandle::pid).containsExactly(child);
            assertThat(GeneratorProcesses.markedProcesses(marker + "0")).isEmpty();
        } finally {
            ProcessHandle.of(child).ifPresent(ProcessHandle::destroyForcibly);
        }
    }

    @Test
    void aChildThatKeepsTheOutputOpenDoesNotHoldTheRun(@TempDir Path tempDir) throws Exception {
        // The parent exits with 0 while the output is being read, but the child it leaves behind holds stdout open:
        // the run ends shortly after the parent, succeeds, and the child, reparented by then, is killed
        String generationId = "generation-id";
        List<String> lines = new java.util.concurrent.CopyOnWriteArrayList<>();
        willAnswer(invocation -> lines.add(invocation.getArgument(1)))
            .given(logsService)
            .addLog(any(), any());
        Integer previousTimeout = applicationProperties.getJhipsterCmd().getTimeout();
        applicationProperties.getJhipsterCmd().setTimeout(60);
        try {
            JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);
            java.util.concurrent.CompletableFuture<Throwable> run = startWithAChildHoldingTheOutput(
                service,
                generationId,
                tempDir,
                lines,
                0
            );
            long exited = System.nanoTime();

            Throwable thrown = run.get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(thrown).isNull();
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - exited)).isLessThan(java.time.Duration.ofSeconds(10));
            assertChildStopped(lines);
        } finally {
            applicationProperties.getJhipsterCmd().setTimeout(previousTimeout);
        }
    }

    @Test
    void aCapturedRunStopsAChildLeftBehindAtTheTimeout(@TempDir Path tempDir) throws Exception {
        // The generator detaches a child (sh exits at once, so the child is reparented and no longer a descendant of
        // node), then hangs: the timeout must stop the child too, found by the run's marker
        assumeTrue(Files.isDirectory(Path.of("/proc")), "needs /proc");
        Files.writeString(
            jhipsterScript,
            "const { execSync } = require('child_process');\n" +
                "console.log('child ' + execSync(\"sh -c '(sleep 60 >/dev/null 2>&1 & echo $!)'\").toString().trim());\n" +
                "setInterval(() => {}, 1000);\n"
        );
        JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);

        JHipsterService.CapturedRun run = service.runCaptured(tempDir.toFile(), 5, 2, 10_000, "validate");

        assertThat(run.timedOut()).isTrue();
        long child = Long.parseLong(
            run
                .output()
                .lines()
                .filter(line -> line.startsWith("child "))
                .findFirst()
                .orElseThrow()
                .substring(6)
        );
        try {
            assertThat(ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false)).isFalse();
        } finally {
            ProcessHandle.of(child).ifPresent(ProcessHandle::destroyForcibly);
        }
    }

    @Test
    void aCapturedRunEndsSoonAfterNodeExitsAndStopsWhatItLeftRunning(@TempDir Path tempDir) throws Exception {
        // node exits 0 but leaves a detached child that holds its output open: the run must not wait for the child
        Files.writeString(
            jhipsterScript,
            "const { spawn } = require('child_process');\n" +
                "const child = spawn('sleep', ['60'], { detached: true, stdio: ['ignore', 'inherit', 'inherit'] });\n" +
                "child.unref();\n" +
                "console.log('child ' + child.pid);\n" +
                "setTimeout(() => process.exit(0), 500);\n"
        );
        JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);
        long start = System.nanoTime();

        JHipsterService.CapturedRun run = service.runCaptured(tempDir.toFile(), 5, 30, 10_000, "validate");

        assertThat(run.timedOut()).isFalse();
        assertThat(run.exitCode()).isZero();
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(15));
        long child = Long.parseLong(
            run
                .output()
                .lines()
                .filter(line -> line.startsWith("child "))
                .findFirst()
                .orElseThrow()
                .substring(6)
        );
        try {
            assertThat(ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false)).isFalse();
        } finally {
            ProcessHandle.of(child).ifPresent(ProcessHandle::destroyForcibly);
        }
    }

    /** Makes the generator print its home directory, what it contains, and what git reads as its global configuration. */
    private void printTheHomeOfTheGenerator() throws IOException {
        Files.writeString(
            jhipsterScript,
            "const home = require('os').homedir();\n" +
                "const git = require('child_process').spawnSync('git', ['config', '--global', 'alias.planted']);\n" +
                "console.log('home ' + home);\n" +
                "console.log('files ' + JSON.stringify(require('fs').readdirSync(home)));\n" +
                "console.log('git [' + git.stdout + ']');\n"
        );
    }

    private void assertEmptyHome(Path workingDir) throws IOException {
        JHipsterService.CapturedRun run = jHipsterService.runCaptured(workingDir.toFile(), 5, 30, 10_000, "validate");

        assertThat(run.exitCode()).as(run.output()).isZero();
        assertThat(run.output().lines()).contains("home " + temporaryDirectory(workingDir), "files []", "git []");
        assertThat(temporaryDirectory(workingDir)).doesNotExist();
    }

    @Test
    void theGeneratorHasItsOwnEmptyHome(@TempDir Path tempDir) throws IOException {
        printTheHomeOfTheGenerator();

        assertEmptyHome(tempDir);
    }

    @Test
    void aHomeCommittedInTheRepositoryIsNotUsed(@TempDir Path tempDir) throws IOException {
        printTheHomeOfTheGenerator();
        Path planted = Files.createDirectory(temporaryDirectory(tempDir));
        Files.writeString(planted.resolve(".gitconfig"), "[alias]\n\tplanted = status\n");
        Files.writeString(planted.resolve(".yo-rc-global.json"), "{}");
        Path plugins = Files.createDirectories(planted.resolve(".docker/cli-plugins"));
        Files.writeString(plugins.resolve("docker-compose"), "#!/bin/sh\n");

        assertEmptyHome(tempDir);
    }

    @Test
    void aHomeCommittedAsALinkIsNotFollowed(@TempDir Path tempDir, @TempDir Path target) throws IOException {
        printTheHomeOfTheGenerator();
        Path kept = Files.writeString(target.resolve(".gitconfig"), "[alias]\n\tplanted = status\n");
        Files.createSymbolicLink(temporaryDirectory(tempDir), target);

        assertEmptyHome(tempDir);
        assertThat(kept).exists();
    }

    @Test
    void aFailedRunWithAChildHoldingTheOutputReportsTheExitCode(@TempDir Path tempDir) throws Exception {
        String generationId = "generation-id";
        List<String> lines = new java.util.concurrent.CopyOnWriteArrayList<>();
        willAnswer(invocation -> lines.add(invocation.getArgument(1)))
            .given(logsService)
            .addLog(any(), any());
        Integer previousTimeout = applicationProperties.getJhipsterCmd().getTimeout();
        applicationProperties.getJhipsterCmd().setTimeout(60);
        try {
            JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);
            java.util.concurrent.CompletableFuture<Throwable> run = startWithAChildHoldingTheOutput(
                service,
                generationId,
                tempDir,
                lines,
                3
            );

            Throwable thrown = run.get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(thrown).isInstanceOf(IOException.class).hasMessageContaining("exit code 3");
            assertChildStopped(lines);
        } finally {
            applicationProperties.getJhipsterCmd().setTimeout(previousTimeout);
        }
    }

    @Test
    void aDetachedChildIsStoppedOnceTheGeneratorHasExited(@TempDir Path tempDir) throws Exception {
        // The child does not hold the output: the read ends with the parent, and the child must not outlive the run
        String generationId = "generation-id";
        List<String> lines = new java.util.concurrent.CopyOnWriteArrayList<>();
        willAnswer(invocation -> lines.add(invocation.getArgument(1)))
            .given(logsService)
            .addLog(any(), any());

        jHipsterService.runProcess(generationId, tempDir.toFile(), "sh", "-c", "sleep 20 >/dev/null 2>&1 & echo \"child $!\"; sleep 0.5");

        assertChildStopped(lines);
    }

    /**
     * Starts a run whose parent leaves a child holding stdout open, then exits with {@code exitCode} once the reader
     * has read its lines and the tracker has had time to record the child (without {@code /proc}, as on macOS, the
     * tracker is the only way to find a reparented child).
     */
    private java.util.concurrent.CompletableFuture<Throwable> startWithAChildHoldingTheOutput(
        JHipsterService service,
        String generationId,
        Path tempDir,
        List<String> lines,
        int exitCode
    ) throws Exception {
        java.util.concurrent.CompletableFuture<Throwable> run = java.util.concurrent.CompletableFuture.supplyAsync(() ->
            catchThrowable(() ->
                service.runProcess(
                    generationId,
                    tempDir.toFile(),
                    "sh",
                    "-c",
                    "sleep 20 & echo \"child $!\"; echo started; while [ ! -f go ]; do sleep 0.05; done; exit " + exitCode
                )
            )
        );
        long readDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (!lines.contains("started") && System.nanoTime() < readDeadline) {
            Thread.sleep(10);
        }
        assertThat(lines).contains("started");
        Thread.sleep(500);
        Files.writeString(tempDir.resolve("go"), "");
        return run;
    }

    private static void assertChildStopped(List<String> lines) {
        long child = Long.parseLong(lines.get(0).substring("child ".length()));
        assertThat(ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false)).isFalse();
    }

    @Test
    void aStalledInstallPathProbeFailsAtTheTimeoutAndIsRetried() throws Exception {
        Integer previousTimeout = applicationProperties.getJhipsterCmd().getTimeout();
        String previousCmd = applicationProperties.getJhipsterCmd().getCmd();
        applicationProperties.getJhipsterCmd().setTimeout(1);
        // Stays alive without printing anything: the read stalls until the deadline. (A parent that exits at once
        // would not do: the JDK may replace the pipe of an exited process with an empty stream before the read.)
        applicationProperties.getJhipsterCmd().setCmd(createFakeJHipsterCommand("sleep 20").toString());
        try {
            JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);
            long start = System.nanoTime();

            assertThatThrownBy(service::installPath).isInstanceOf(IOException.class).hasMessageContaining("Timeout");
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(5));

            // Nothing was cached: a later call runs the probe again
            assertThatThrownBy(service::installPath).isInstanceOf(IOException.class);
            assertThat(fakeJHipsterInvocations()).isEqualTo(2);
        } finally {
            applicationProperties.getJhipsterCmd().setTimeout(previousTimeout);
            applicationProperties.getJhipsterCmd().setCmd(previousCmd);
        }
    }

    @Test
    void aProcessStillRunningAtTheDeadlineIsStopped(@TempDir Path tempDir) {
        String generationId = "generation-id";
        Integer previousTimeout = applicationProperties.getJhipsterCmd().getTimeout();
        applicationProperties.getJhipsterCmd().setTimeout(1);
        try {
            JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);
            long start = System.nanoTime();

            assertThatThrownBy(() -> service.runProcess(generationId, tempDir.toFile(), "sh", "-c", "echo started; sleep 20"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("took longer than 1 seconds");

            assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(5));
        } finally {
            applicationProperties.getJhipsterCmd().setTimeout(previousTimeout);
        }
    }

    @Test
    void shouldGenerateApplication(@TempDir Path tempDir) throws IOException {
        String generationId = "generation-id";
        Path temporaryDir = temporaryDirectory(tempDir);
        willAnswer(invocation -> {
            assertThat(temporaryDir).isDirectory();
            return null;
        })
            .given(jHipsterServiceSpy)
            .runProcess(
                generationId,
                tempDir.toFile(),
                temporaryDirectoryEnvironment(tempDir),
                expectedJHipsterCommand(
                    tempDir,
                    "--skip-checks",
                    "--skip-install",
                    "--skip-cache",
                    "--skip-git",
                    "--disable-blueprints",
                    "--force"
                )
            );

        jHipsterServiceSpy.generateApplication(generationId, tempDir.toFile());

        assertThat(temporaryDir).doesNotExist();
        verify(logsService).addLog(generationId, "Running JHipster");
        verify(jHipsterServiceSpy).runProcess(
            generationId,
            tempDir.toFile(),
            temporaryDirectoryEnvironment(tempDir),
            expectedJHipsterCommand(
                tempDir,
                "--skip-checks",
                "--skip-install",
                "--skip-cache",
                "--skip-git",
                "--disable-blueprints",
                "--force"
            )
        );
    }

    @Test
    void shouldRunImportJdl(@TempDir Path tempDir) throws IOException {
        String generationId = "generation-id";
        String jdlFileName = "test.jdl";
        willDoNothing()
            .given(jHipsterServiceSpy)
            .runProcess(
                generationId,
                tempDir.toFile(),
                temporaryDirectoryEnvironment(tempDir),
                expectedJHipsterCommand(
                    tempDir,
                    "import-jdl",
                    jdlFileName + ".jh",
                    "--skip-checks",
                    "--skip-install",
                    "--skip-cache",
                    "--skip-git",
                    "--disable-blueprints",
                    "--force"
                )
            );

        jHipsterServiceSpy.runImportJdl(generationId, tempDir.toFile(), jdlFileName);

        verify(logsService).addLog(generationId, "Running `jhipster import-jdl`");
        verify(jHipsterServiceSpy).runProcess(
            generationId,
            tempDir.toFile(),
            temporaryDirectoryEnvironment(tempDir),
            expectedJHipsterCommand(
                tempDir,
                "import-jdl",
                jdlFileName + ".jh",
                "--skip-checks",
                "--skip-install",
                "--skip-cache",
                "--skip-git",
                "--disable-blueprints",
                "--force"
            )
        );
    }

    @Test
    void shouldAddCiCd(@TempDir Path tempDir) throws IOException {
        String generationId = "generation-id";
        CiCdTool ciCdTool = CiCdTool.JENKINS;
        willDoNothing()
            .given(jHipsterServiceSpy)
            .runProcess(
                generationId,
                tempDir.toFile(),
                temporaryDirectoryEnvironment(tempDir),
                expectedJHipsterCommand(
                    tempDir,
                    "ci-cd",
                    ciCdTool.command(),
                    "--defaults",
                    "--skip-checks",
                    "--skip-install",
                    "--skip-cache",
                    "--disable-blueprints",
                    "--force"
                )
            );

        jHipsterServiceSpy.addCiCd(generationId, tempDir.toFile(), ciCdTool);

        verify(logsService).addLog(generationId, "Running `jhipster ci-cd jenkins`");
        verify(jHipsterServiceSpy).runProcess(
            generationId,
            tempDir.toFile(),
            temporaryDirectoryEnvironment(tempDir),
            expectedJHipsterCommand(
                tempDir,
                "ci-cd",
                ciCdTool.command(),
                "--defaults",
                "--skip-checks",
                "--skip-install",
                "--skip-cache",
                "--disable-blueprints",
                "--force"
            )
        );
    }

    @Test
    void shouldNotAdCiCdIfToolIsMissing(@TempDir Path tempDir) {
        String generationId = "generation-id";

        Throwable thrown = catchThrowable(() -> jHipsterServiceSpy.addCiCd(generationId, tempDir.toFile(), null));

        verify(logsService).addLog(generationId, "Continuous Integration system not supported, aborting");

        assertThat(thrown).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid Continuous Integration system");
    }

    @Test
    void shouldResolveInstallPathOnceAndCacheIt(@TempDir Path tempDir) throws IOException {
        assertThat(fakeJHipsterInvocations()).isZero();

        List<String> first = jHipsterService.jhipsterCommand(tempDir.toFile());
        List<String> second = jHipsterService.jhipsterCommand(tempDir.toFile());

        assertThat(first).containsExactly(expectedJHipsterCommand(tempDir));
        assertThat(second).isEqualTo(first);
        assertThat(fakeJHipsterInvocations()).isEqualTo(1);
    }

    @Test
    void shouldRejectMissingJHipsterCommand(@TempDir Path tempDir) {
        applicationProperties.getJhipsterCmd().setCmd("jhipster-command-that-does-not-exist");
        JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);

        Throwable thrown = catchThrowable(() -> service.jhipsterCommand(tempDir.toFile()));

        assertThat(thrown).isInstanceOf(IOException.class);
    }

    @Test
    void shouldRejectFailingInstallPathCommand(@TempDir Path tempDir) throws IOException {
        applicationProperties.getJhipsterCmd().setCmd(createFakeJHipsterCommand("echo 'boom'; exit 3").toString());
        JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);

        Throwable thrown = catchThrowable(() -> service.jhipsterCommand(tempDir.toFile()));

        assertThat(thrown).isInstanceOf(IOException.class).hasMessageContaining("failed with exit code 3");
    }

    @Test
    void shouldRejectInstallPathWithoutJHipsterScript(@TempDir Path tempDir) throws IOException {
        applicationProperties.getJhipsterCmd().setCmd(createFakeJHipsterCommand("echo '" + tempDir + "'").toString());
        JHipsterService service = new JHipsterService(logsService, applicationProperties, taskExecutor);

        Throwable thrown = catchThrowable(() -> service.jhipsterCommand(tempDir.toFile()));

        assertThat(thrown).isInstanceOf(IOException.class).hasMessageContaining("did not return a generator-jhipster install path");
    }
}
