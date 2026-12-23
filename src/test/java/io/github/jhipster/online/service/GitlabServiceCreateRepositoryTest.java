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
import static org.mockito.Mockito.mock;

import com.sun.net.httpserver.HttpServer;
import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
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
            mock(GeneratorService.class),
            properties,
            mock(LogsService.class),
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
}
