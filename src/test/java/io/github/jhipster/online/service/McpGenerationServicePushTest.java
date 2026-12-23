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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The repository a push goes to: created, or reused when an earlier push left it empty. */
class McpGenerationServicePushTest {

    private final GitService gitService = mock(GitService.class);
    private final GithubService githubService = mock(GithubService.class);
    private final GitlabService gitlabService = mock(GitlabService.class);
    private final LogsService logsService = mock(LogsService.class);
    private final User user = new User();
    private McpGenerationService service;

    @BeforeEach
    void setUp() {
        service = new McpGenerationService(
            new ApplicationProperties(),
            mock(JHipsterService.class),
            gitService,
            githubService,
            gitlabService,
            logsService
        );
    }

    private static File application(Path tempDir) throws IOException {
        return Files.createDirectories(tempDir.resolve("app")).toFile();
    }

    @Test
    void createsTheRepositoryWhenNoneIsLeftEmpty(@TempDir Path tempDir) throws Exception {
        given(githubService.findEmptyRepository(user, "acme", "shop", true)).willReturn(Optional.empty());
        given(githubService.createRepository(user, "acme", "shop", true)).willReturn("https://github.test/acme/shop");
        File dir = application(tempDir);

        String url = service.pushToNewRepository(
            user,
            "task",
            dir,
            new McpGenerationService.Repository(GitProvider.GITHUB, "acme", "shop"),
            true
        );

        assertThat(url).isEqualTo("https://github.test/acme/shop");
        verify(gitService).pushNewApplicationToGit(user, dir, "acme", "shop", GitProvider.GITHUB);
    }

    @Test
    void reusesTheEmptyRepositoryAFailedPushLeft(@TempDir Path tempDir) throws Exception {
        given(gitlabService.findEmptyRepository(user, "acme", "shop", false)).willReturn(Optional.of("https://gitlab.test/acme/shop"));
        File dir = application(tempDir);

        String url = service.pushToNewRepository(
            user,
            "task",
            dir,
            new McpGenerationService.Repository(GitProvider.GITLAB, "acme", "shop"),
            false
        );

        assertThat(url).isEqualTo("https://gitlab.test/acme/shop");
        verify(gitlabService, never()).createRepository(any(), anyString(), anyString(), anyBoolean());
        verify(gitService).pushNewApplicationToGit(user, dir, "acme", "shop", GitProvider.GITLAB);
    }

    @Test
    void aFailedPushTellsTheUserTheRepositoryIsLeftEmpty(@TempDir Path tempDir) throws Exception {
        given(githubService.findEmptyRepository(user, "acme", "shop", true)).willReturn(Optional.empty());
        given(githubService.createRepository(user, "acme", "shop", true)).willReturn("https://github.test/acme/shop");
        File dir = application(tempDir);
        willThrow(new IOException("rejected")).given(gitService).pushNewApplicationToGit(user, dir, "acme", "shop", GitProvider.GITHUB);

        assertThatThrownBy(() ->
            service.pushToNewRepository(user, "task", dir, new McpGenerationService.Repository(GitProvider.GITHUB, "acme", "shop"), true)
        ).hasMessage("rejected");

        verify(logsService).addLog(eq("task"), contains("retry with the same name"));
        assertThat(dir).doesNotExist();
    }
}
