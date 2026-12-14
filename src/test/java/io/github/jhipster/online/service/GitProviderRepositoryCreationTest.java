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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import java.io.File;
import org.gitlab.api.GitlabAPI;
import org.gitlab.api.TokenType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.kohsuke.github.GHCreateRepositoryBuilder;
import org.kohsuke.github.GitHub;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

/**
 * The website's Git flows generate the application before they create the remote repository, so a busy or failed
 * generator does not leave an empty repository that blocks a retry with the same name.
 */
class GitProviderRepositoryCreationTest {

    private static final String APPLICATION_ID = "app-id";
    private static final String CONFIGURATION = "{}";

    private GeneratorService generatorService;
    private LogsService logsService;
    private User user;

    @BeforeEach
    void setUp() {
        generatorService = mock(GeneratorService.class);
        logsService = mock(LogsService.class);
        user = new User();
        user.setLogin("jane");
        user.setGithubUser("jane");
        user.setGithubOAuthToken("github-token");
        user.setGitlabUser("jane");
        user.setGitlabOAuthToken("gitlab-token");
    }

    @Test
    void aFullQueueCreatesNoGitHubRepository() throws Exception {
        when(generatorService.generateGitApplication(APPLICATION_ID, CONFIGURATION)).thenThrow(
            new GeneratorQueue.GeneratorBusyException("The generator is busy, please retry later")
        );
        GithubService githubService = new GithubService(
            generatorService,
            logsService,
            new ApplicationProperties(),
            mock(GitCompanyRepository.class),
            mock(UserRepository.class)
        );

        try (MockedStatic<GitHub> gitHub = mockStatic(GitHub.class)) {
            githubService.createGitProviderRepository(user, APPLICATION_ID, CONFIGURATION, "jane", "shop");

            gitHub.verify(() -> GitHub.connectUsingOAuth(anyString()), never());
        }
        verify(logsService).addLog(APPLICATION_ID, "Generation failed");
        verify(generatorService, never()).pushGeneratedApplication(any(), any(), any(), any(), any(), any());
    }

    @Test
    void aFullQueueCreatesNoGitLabProject() throws Exception {
        when(generatorService.generateGitApplication(APPLICATION_ID, CONFIGURATION)).thenThrow(
            new GeneratorQueue.GeneratorBusyException("The generator is busy, please retry later")
        );
        GitlabService gitlabService = new GitlabService(
            generatorService,
            new ApplicationProperties(),
            logsService,
            mock(UserRepository.class),
            mock(GitCompanyRepository.class)
        );

        try (MockedStatic<GitlabAPI> gitlab = mockStatic(GitlabAPI.class)) {
            gitlabService.createGitProviderRepository(user, APPLICATION_ID, CONFIGURATION, "jane", "shop");

            gitlab.verify(() -> GitlabAPI.connect(any(), any(), any(TokenType.class)), never());
        }
        verify(logsService).addLog(APPLICATION_ID, "Generation failed");
        verify(generatorService, never()).pushGeneratedApplication(any(), any(), any(), any(), any(), any());
    }

    @Test
    void theRepositoryIsCreatedOnceTheApplicationIsGenerated() throws Exception {
        File workingDir = new File("generated");
        when(generatorService.generateGitApplication(APPLICATION_ID, CONFIGURATION)).thenReturn(workingDir);
        GitHub connection = mock(GitHub.class);
        GHCreateRepositoryBuilder builder = mock(GHCreateRepositoryBuilder.class);
        when(connection.createRepository("shop")).thenReturn(builder);
        GithubService githubService = new GithubService(
            generatorService,
            logsService,
            new ApplicationProperties(),
            mock(GitCompanyRepository.class),
            mock(UserRepository.class)
        );

        try (MockedStatic<GitHub> gitHub = mockStatic(GitHub.class)) {
            gitHub.when(() -> GitHub.connectUsingOAuth("github-token")).thenReturn(connection);

            githubService.createGitProviderRepository(user, APPLICATION_ID, CONFIGURATION, "jane", "shop");
        }

        InOrder order = inOrder(generatorService, builder);
        order.verify(generatorService).generateGitApplication(APPLICATION_ID, CONFIGURATION);
        order.verify(builder).create();
        order.verify(generatorService).pushGeneratedApplication(user, APPLICATION_ID, workingDir, "jane", "shop", GitProvider.GITHUB);
        verify(logsService).addLog(APPLICATION_ID, "Generation finished");
    }
}
