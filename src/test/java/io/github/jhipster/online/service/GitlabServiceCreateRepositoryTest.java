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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.sun.net.httpserver.HttpServer;
import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The project GitLab creates must be at the path the push goes to. */
class GitlabServiceCreateRepositoryTest {

    private HttpServer server;

    private final List<String> projectRequests = new CopyOnWriteArrayList<>();

    private final GeneratorService generatorService = mock(GeneratorService.class);

    private final LogsService logsService = mock(LogsService.class);

    /** The project at jane/shop.api, when there is one, and its branches. */
    private volatile String existingProject;

    private volatile String branches = "[]";

    private GitlabService service;

    private User user;

    @BeforeEach
    void startGitlab() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body;
            if (path.equals("/api/v4/user")) {
                body = "{\"id\":7,\"username\":\"jane\"}";
            } else if (path.startsWith("/api/v4/groups/")) {
                body = "{\"id\":42,\"path\":\"shop-team\",\"name\":\"shop-team\"}";
            } else if (existingProject != null && path.equals("/api/v4/projects/jane/shop.api")) {
                body = existingProject;
            } else if (path.equals("/api/v4/projects/1/repository/branches")) {
                // The client asks for the next page until one is empty
                String query = exchange.getRequestURI().getQuery();
                body = query != null && query.matches("(.*&)?page=([2-9]|\\d{2,}).*") ? "[]" : branches;
            } else if (path.startsWith("/api/v4/projects/")) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            } else if (path.equals("/api/v4/projects") && "POST".equals(exchange.getRequestMethod())) {
                String query = exchange.getRequestURI().getRawQuery();
                String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                projectRequests.add(URLDecoder.decode((query == null ? "" : query) + "&" + form, StandardCharsets.UTF_8));
                body = "{\"id\":1,\"web_url\":\"https://gitlab.example/x\"}";
            } else {
                body = "{}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(path.equals("/api/v4/projects") ? 201 : 200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        ApplicationProperties properties = new ApplicationProperties();
        properties.getGitlab().setHost("http://127.0.0.1:" + server.getAddress().getPort());
        service = new GitlabService(
            generatorService,
            properties,
            logsService,
            mock(UserRepository.class),
            mock(GitCompanyRepository.class)
        );
        user = new User();
        user.setLogin("jane");
        user.setGitlabUser("jane");
        user.setGitlabOAuthToken("a-gitlab-token");
    }

    @AfterEach
    void stopGitlab() {
        server.stop(0);
    }

    @Test
    void sendsThePathWithTheName() throws Exception {
        service.createRepository(user, "jane", "shop.api", true);
        assertThat(projectRequests).hasSize(1);
        assertThat(projectRequests.get(0)).contains("name=shop.api").contains("path=shop.api").contains("visibility=private");
    }

    @Test
    void createsAGroupProjectInTheGroupsNamespace() throws Exception {
        service.createRepository(user, "shop-team", "shop.api", false);
        assertThat(projectRequests).hasSize(1);
        assertThat(projectRequests.get(0)).contains("path=shop.api").contains("namespace_id=42").contains("visibility=public");
    }

    @Test
    void theWebsiteCreatesTheProjectAtThePathOfThePush() throws Exception {
        service.createGitProviderRepository(user, "app-id", "{}", "jane", "shop.api");

        assertThat(projectRequests).hasSize(1);
        assertThat(projectRequests.get(0)).contains("name=shop.api").contains("path=shop.api").doesNotContain("visibility");
        verifyPushed("jane");
    }

    @Test
    void theWebsiteCreatesAGroupProjectInTheGroupsNamespace() throws Exception {
        service.createGitProviderRepository(user, "app-id", "{}", "shop-team", "shop.api");

        assertThat(projectRequests).hasSize(1);
        assertThat(projectRequests.get(0)).contains("path=shop.api").contains("namespace_id=42").doesNotContain("visibility");
        verifyPushed("shop-team");
    }

    @Test
    void aWebsiteRetryUsesTheEmptyProjectAFailedPushLeft() throws Exception {
        existingProject = project("jane/shop.api");

        service.createGitProviderRepository(user, "app-id", "{}", "jane", "shop.api");

        assertThat(projectRequests).isEmpty();
        verify(logsService).addLog("app-id", "Using the empty internal GitLab repository jane/shop.api");
        verifyPushed("jane");
    }

    @Test
    void aProjectWithABranchOrAnotherPathIsNotReused() throws Exception {
        existingProject = project("jane/shop.api");
        branches = "[{\"name\":\"main\"}]";
        service.createGitProviderRepository(user, "app-id", "{}", "jane", "shop.api");
        assertThat(projectRequests).hasSize(1);

        // GitLab answers a request for the old path of a renamed project with the renamed project
        existingProject = project("jane/store");
        branches = "[]";
        service.createGitProviderRepository(user, "app-id", "{}", "jane", "shop.api");
        assertThat(projectRequests).hasSize(2);
    }

    @Test
    void anEmptyProjectIsFoundOnlyWithTheRequestedVisibility() throws Exception {
        existingProject = project("jane/shop.api", "private");
        assertThat(service.findEmptyRepository(user, "jane", "shop.api", true)).contains("https://gitlab.example/x");
        assertThat(service.findEmptyRepository(user, "jane", "shop.api", false)).isEmpty();

        existingProject = project("jane/shop.api", "public");
        assertThat(service.findEmptyRepository(user, "jane", "shop.api", true)).isEmpty();
        assertThat(service.findEmptyRepository(user, "jane", "shop.api", false)).contains("https://gitlab.example/x");
    }

    private static String project(String path) {
        return project(path, "internal");
    }

    private static String project(String path, String visibility) {
        return (
            "{\"id\":1,\"web_url\":\"https://gitlab.example/x\",\"visibility\":\"" +
            visibility +
            "\",\"path_with_namespace\":\"" +
            path +
            "\"}"
        );
    }

    private void verifyPushed(String group) throws Exception {
        verify(generatorService).pushGeneratedApplication(eq(user), eq("app-id"), any(), eq(group), eq("shop.api"), eq(GitProvider.GITLAB));
        verify(logsService).addLog("app-id", "Generation finished");
    }
}
