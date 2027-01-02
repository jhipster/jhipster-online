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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import java.net.URL;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.kohsuke.github.GHBranch;
import org.kohsuke.github.GHFileNotFoundException;
import org.kohsuke.github.GHRepository;
import org.kohsuke.github.GitHub;
import org.mockito.MockedStatic;

/** Only an existing repository with nothing pushed and the requested visibility can be reused by a retry. */
class GithubServiceFindEmptyRepositoryTest {

    private final GitHub connection = mock(GitHub.class);
    private final GHRepository repository = mock(GHRepository.class);
    private GithubService githubService;
    private User user;

    @BeforeEach
    void setUp() throws Exception {
        user = new User();
        user.setLogin("jane");
        user.setGithubUser("jane");
        user.setGithubOAuthToken("github-token");
        githubService = new GithubService(
            mock(GeneratorService.class),
            mock(LogsService.class),
            new ApplicationProperties(),
            mock(GitCompanyRepository.class),
            mock(UserRepository.class)
        );
        when(repository.getHtmlUrl()).thenReturn(new URL("https://github.test/jane/shop"));
        when(repository.getFullName()).thenReturn("jane/shop");
        when(repository.isPrivate()).thenReturn(true);
        when(repository.getBranches()).thenReturn(Map.of());
    }

    private java.util.Optional<String> find(boolean privateRepository) throws Exception {
        try (MockedStatic<GitHub> gitHub = mockStatic(GitHub.class)) {
            gitHub.when(() -> GitHub.connectUsingOAuth("github-token")).thenReturn(connection);
            return githubService.findEmptyRepository(user, "jane", "shop", privateRepository);
        }
    }

    @Test
    void anEmptyRepositoryIsFound() throws Exception {
        when(connection.getRepository("jane/shop")).thenReturn(repository);

        assertThat(find(true)).contains("https://github.test/jane/shop");
    }

    @Test
    void aMissingRepositoryIsNotFound() throws Exception {
        when(connection.getRepository("jane/shop")).thenThrow(new GHFileNotFoundException("Not Found"));

        assertThat(find(true)).isEmpty();
    }

    @Test
    void aRepositoryWithABranchIsNotReused() throws Exception {
        when(connection.getRepository("jane/shop")).thenReturn(repository);
        when(repository.getBranches()).thenReturn(Map.of("main", mock(GHBranch.class)));

        assertThat(find(true)).isEmpty();
    }

    @Test
    void aPublicRepositoryIsNotReusedForAPrivateApplication() throws Exception {
        when(connection.getRepository("jane/shop")).thenReturn(repository);
        when(repository.isPrivate()).thenReturn(false);

        assertThat(find(true)).isEmpty();
    }

    @Test
    void aRenamedRepositoryIsNotReusedUnderItsOldName() throws Exception {
        when(connection.getRepository("jane/shop")).thenReturn(repository);
        when(repository.getFullName()).thenReturn("jane/store");

        assertThat(find(true)).isEmpty();
    }
}
