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

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StopWatch;
import org.zeroturnaround.zip.ZipUtil;

@Service
public class GeneratorService {

    public static final String JHIPSTER = "jhipster";

    public static final String APPLICATIONS = "applications";

    public static final String OS_TEMP_DIR = System.getProperty("java.io.tmpdir");

    public static final String FILE_SEPARATOR = System.getProperty("file.separator");

    /**
     * How long a zip download waits for a free generator. It answers in the same request, with no progress shown, so
     * it gets a short wait instead of the queue timeout: when the queue is still full, the caller gets a 503.
     */
    public static final long DOWNLOAD_QUEUE_WAIT_SECONDS = 20;

    private final Logger log = LoggerFactory.getLogger(GeneratorService.class);

    private final ApplicationProperties applicationProperties;

    private final GitService gitService;

    private final JHipsterService jHipsterService;

    private final LogsService logsService;

    public GeneratorService(
        ApplicationProperties applicationProperties,
        GitService gitService,
        JHipsterService jHipsterService,
        LogsService logsService
    ) {
        this.applicationProperties = applicationProperties;
        this.gitService = gitService;
        this.jHipsterService = jHipsterService;
        this.logsService = logsService;
    }

    /**
     * Generates the application, zips it and returns the zip, for the website's download. The task of this flow ends
     * here, and the generated folder and zip are deleted once read.
     */
    public byte[] generateZippedApplication(String applicationId, String applicationConfiguration) throws IOException {
        StopWatch watch = new StopWatch();
        watch.start();
        File workingDir = workingDir(applicationId);
        File zip = new File(workingDir + ".zip");
        boolean succeeded = false;
        try {
            generateApplication(applicationId, applicationConfiguration, DOWNLOAD_QUEUE_WAIT_SECONDS);
            ZipUtil.pack(workingDir, zip);
            byte[] content = FileUtils.readFileToByteArray(zip);
            succeeded = true;
            watch.stop();
            log.info("Zipped application generated in {} ms", watch.getTotalTimeMillis());
            return content;
        } finally {
            FileUtils.deleteQuietly(workingDir);
            FileUtils.deleteQuietly(zip);
            try {
                this.logsService.addLog(applicationId, succeeded ? LogsService.GENERATION_FINISHED : LogsService.GENERATION_FAILED);
            } catch (RuntimeException e) {
                // The download itself does not depend on its task: never replace its result or its error
                log.warn("Could not end the task of download {}", applicationId, e);
            }
        }
    }

    /**
     * Generates the application of a website Git flow in its working folder, before anything is created on the Git
     * provider: when the generator is busy or fails, no empty remote repository is left behind. Push the folder with
     * {@link #pushGeneratedApplication}, or delete it with {@link #deleteGeneratedApplication} when the flow stops.
     */
    public File generateGitApplication(String applicationId, String applicationConfiguration) throws IOException {
        try {
            return generateApplication(applicationId, applicationConfiguration, Long.MAX_VALUE);
        } catch (IOException | RuntimeException e) {
            FileUtils.deleteQuietly(workingDir(applicationId));
            throw e;
        }
    }

    /** Pushes an application generated by {@link #generateGitApplication} to its new remote repository, then deletes it. */
    public void pushGeneratedApplication(
        User user,
        String applicationId,
        File workingDir,
        String githubOrganization,
        String repositoryName,
        GitProvider gitProvider
    ) throws IOException, GitAPIException, URISyntaxException {
        this.logsService.addLog(applicationId, "Pushing the application to the Git remote repository");
        try {
            this.gitService.pushNewApplicationToGit(user, workingDir, githubOrganization, repositoryName, gitProvider);
        } catch (IOException | GitAPIException | URISyntaxException | RuntimeException e) {
            this.logsService.addLog(applicationId, pushFailedMessage(githubOrganization + "/" + repositoryName));
            throw e;
        }
        this.logsService.addLog(applicationId, "Application successfully pushed!");
        this.gitService.cleanUpDirectory(workingDir);
    }

    /** What to do about the repository {@code label} ({@code organization/name}) after a failed push. */
    static String pushFailedMessage(String label) {
        return (
            "The push failed. Check " +
            label +
            " before retrying: the push may have reached it. If it is still empty, retry with the same name to use it, or delete it."
        );
    }

    /** Deletes an application generated by {@link #generateGitApplication} that will not be pushed. */
    public void deleteGeneratedApplication(File workingDir) {
        FileUtils.deleteQuietly(workingDir);
    }

    private File workingDir(String applicationId) {
        final String fromConfig = applicationProperties.getTmpFolder();
        final String tempDir = StringUtils.isBlank(fromConfig) ? OS_TEMP_DIR : fromConfig;
        return new File(String.join(FILE_SEPARATOR, tempDir, JHIPSTER, APPLICATIONS, applicationId));
    }

    private File generateApplication(String applicationId, String applicationConfiguration, long queueWaitSeconds) throws IOException {
        final File workingDir = workingDir(applicationId);
        FileUtils.forceMkdir(workingDir);
        this.generateYoRc(applicationId, workingDir, applicationConfiguration);
        log.info(".yo-rc.json created");
        this.jHipsterService.generateApplication(applicationId, workingDir, queueWaitSeconds);
        log.info("Application generated");
        return workingDir;
    }

    private void generateYoRc(String applicationId, File workingDir, String applicationConfiguration) throws IOException {
        this.logsService.addLog(applicationId, "Creating `.yo-rc.json` file");
        // removed the catch/log/throw since the exception is handled in calling code.
        PrintWriter writer = new PrintWriter(workingDir + "/.yo-rc.json", StandardCharsets.UTF_8);
        writer.print(applicationConfiguration);
        writer.close();
    }
}
