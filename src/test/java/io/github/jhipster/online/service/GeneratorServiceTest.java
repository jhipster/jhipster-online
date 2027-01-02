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

import static io.github.jhipster.online.service.GeneratorService.*;
import static java.util.Arrays.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.zeroturnaround.zip.ZipUtil;

@ExtendWith({ SpringExtension.class, MockitoExtension.class })
@MockitoSettings(strictness = Strictness.LENIENT)
@EnableConfigurationProperties(value = ApplicationProperties.class)
@TestPropertySource("classpath:config/application.yml")
class GeneratorServiceTest {

    private final String applicationId = "app-id";
    private final String applicationConfiguration = "app-config";

    @Autowired
    private ApplicationProperties applicationProperties;

    @Mock
    private GitService gitService;

    @Mock
    private JHipsterService jHipsterService;

    @Mock
    private LogsService logsService;

    private GeneratorService generatorService;

    @BeforeEach
    void shouldConstructGeneratorService() {
        generatorService = new GeneratorService(applicationProperties, gitService, jHipsterService, logsService);
    }

    @Test
    void generateZippedApplication() throws IOException {
        final String cwd = buildCwdPath();
        doAnswer(invocation -> {
            FileUtils.writeStringToFile(new File(cwd, "README.md"), "generated", StandardCharsets.UTF_8);
            return null;
        })
            .when(jHipsterService)
            .generateApplication(applicationId, new File(cwd), GeneratorService.DOWNLOAD_QUEUE_WAIT_SECONDS);

        final byte[] result = generatorService.generateZippedApplication(applicationId, applicationConfiguration);

        File zip = writeTemp(result);
        assertThat(new String(ZipUtil.unpackEntry(zip, ".yo-rc.json"), StandardCharsets.UTF_8)).isEqualTo(applicationConfiguration);
        assertThat(ZipUtil.containsEntry(zip, "README.md")).isTrue();
        InOrder inOrder = inOrder(logsService);
        inOrder.verify(logsService).addLog(applicationId, "Creating `.yo-rc.json` file");
        inOrder.verify(logsService).addLog(applicationId, LogsService.GENERATION_FINISHED);
        assertThat(new File(cwd)).doesNotExist();
        assertThat(new File(cwd + ".zip")).doesNotExist();
    }

    @Test
    void generateZippedApplicationEndsItsTaskWhenGenerationFails() throws IOException {
        final String cwd = buildCwdPath();
        doThrow(new IOException("generator failed"))
            .when(jHipsterService)
            .generateApplication(applicationId, new File(cwd), GeneratorService.DOWNLOAD_QUEUE_WAIT_SECONDS);

        assertThatThrownBy(() -> generatorService.generateZippedApplication(applicationId, applicationConfiguration)).isInstanceOf(
            IOException.class
        );

        verify(logsService).addLog(applicationId, LogsService.GENERATION_FAILED);
        verify(logsService, never()).addLog(applicationId, LogsService.GENERATION_FINISHED);
        assertThat(new File(cwd)).doesNotExist();
    }

    @Test
    void generateZippedApplicationIsReturnedWhenItsTaskCannotBeEnded() throws IOException {
        final String cwd = buildCwdPath();
        doThrow(new IllegalStateException("database down")).when(logsService).addLog(applicationId, LogsService.GENERATION_FINISHED);

        final byte[] result = generatorService.generateZippedApplication(applicationId, applicationConfiguration);

        assertThat(result).isNotEmpty();
        assertThat(new File(cwd)).doesNotExist();
        assertThat(new File(cwd + ".zip")).doesNotExist();
    }

    @Test
    void generateZippedApplicationKeepsItsErrorWhenItsTaskCannotBeEnded() throws IOException {
        final String cwd = buildCwdPath();
        doThrow(new IOException("generator failed"))
            .when(jHipsterService)
            .generateApplication(applicationId, new File(cwd), GeneratorService.DOWNLOAD_QUEUE_WAIT_SECONDS);
        doThrow(new IllegalStateException("database down")).when(logsService).addLog(applicationId, LogsService.GENERATION_FAILED);

        assertThatThrownBy(() -> generatorService.generateZippedApplication(applicationId, applicationConfiguration)).hasMessage(
            "generator failed"
        );
        assertThat(new File(cwd)).doesNotExist();
    }

    private static File writeTemp(byte[] content) throws IOException {
        File file = File.createTempFile("generated", ".zip");
        file.deleteOnExit();
        FileUtils.writeByteArrayToFile(file, content);
        return file;
    }

    @Test
    void generateGitApplication() throws GitAPIException, IOException, URISyntaxException {
        User user = mock(User.class);
        final String cwd = buildCwdPath();
        File workingDir = new File(cwd);

        assertThat(generatorService.generateGitApplication(applicationId, applicationConfiguration)).isEqualTo(workingDir);

        verify(logsService).addLog(applicationId, "Creating `.yo-rc.json` file");
        verify(jHipsterService).generateApplication(applicationId, workingDir, Long.MAX_VALUE);
        assertThat(new File(cwd + FILE_SEPARATOR + ".yo-rc.json"))
            .isFile()
            .hasContent(applicationConfiguration);
        verify(gitService, never()).pushNewApplicationToGit(any(), any(), any(), any(), any());

        generatorService.pushGeneratedApplication(user, applicationId, workingDir, "gh-org", "repo", GitProvider.GITHUB);

        verify(logsService).addLog(applicationId, "Pushing the application to the Git remote repository");
        verify(gitService).pushNewApplicationToGit(user, workingDir, "gh-org", "repo", GitProvider.GITHUB);
        verify(logsService).addLog(applicationId, "Application successfully pushed!");
        verify(gitService).cleanUpDirectory(workingDir);
        FileUtils.deleteQuietly(workingDir);
    }

    @Test
    void aFailedPushTellsTheUserWhatToDoWithTheRepository() throws Exception {
        User user = mock(User.class);
        File workingDir = new File(buildCwdPath());
        doThrow(new IOException("rejected"))
            .when(gitService)
            .pushNewApplicationToGit(user, workingDir, "gh-org", "repo", GitProvider.GITHUB);

        assertThatThrownBy(() ->
            generatorService.pushGeneratedApplication(user, applicationId, workingDir, "gh-org", "repo", GitProvider.GITHUB)
        ).hasMessage("rejected");

        verify(logsService).addLog(eq(applicationId), contains("retry with the same name"));
        verify(logsService, never()).addLog(applicationId, "Application successfully pushed!");
    }

    @Test
    void aFailedGitGenerationLeavesNoFolder() throws IOException {
        final String cwd = buildCwdPath();
        doThrow(new GeneratorQueue.GeneratorBusyException("The generator is busy, please retry later"))
            .when(jHipsterService)
            .generateApplication(applicationId, new File(cwd), Long.MAX_VALUE);

        assertThatThrownBy(() -> generatorService.generateGitApplication(applicationId, applicationConfiguration)).isInstanceOf(
            GeneratorQueue.GeneratorBusyException.class
        );
        assertThat(new File(cwd)).doesNotExist();
    }

    private String buildCwdPath() {
        final String fromConfig = applicationProperties.getTmpFolder();
        String workingCopy = StringUtils.isBlank(fromConfig) ? OS_TEMP_DIR : fromConfig;
        // handling the trailing file separator in case we are in windows
        if (workingCopy.endsWith(FILE_SEPARATOR)) {
            int length = workingCopy.length();
            workingCopy = workingCopy.substring(0, length - 1);
        }
        return String.join(FILE_SEPARATOR, asList(workingCopy, JHIPSTER, APPLICATIONS, applicationId));
    }
}
