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

import com.sun.net.httpserver.HttpServer;
import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.GitCompany;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The first GitLab sync after groups moved from their display name to their path removes the row stored under the
 * display name, instead of listing the group twice, and keeps the personal namespace.
 */
@IntegrationTest
class GitlabServiceSyncIT {

    private static final String LOGIN = "gitlab-sync-user";

    private static final java.util.regex.Pattern PAGE = java.util.regex.Pattern.compile("(^|&)page=([2-9]|\\d{2,})");

    @Autowired
    private GitlabService gitlabService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private GitCompanyRepository gitCompanyRepository;

    @Autowired
    private ApplicationProperties applicationProperties;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transaction;

    private HttpServer server;

    private String previousHost;

    @BeforeEach
    void setUp() throws Exception {
        transaction = new TransactionTemplate(transactionManager);
        Map<String, String> responses = Map.of(
            "/api/v4/user",
            "{\"id\":7,\"username\":\"jane\",\"email\":\"jane@example.com\"}",
            "/api/v4/projects",
            "[{\"id\":1,\"path\":\"notes\",\"owner\":{\"id\":7}}]",
            "/api/v4/groups",
            "[{\"id\":42,\"path\":\"engineering-team\",\"full_path\":\"engineering-team\",\"name\":\"Engineering Team\"}]",
            "/api/v4/groups/42/projects",
            "[{\"id\":2,\"path\":\"shop\"}]"
        );
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            // Lists are paginated: only the first page has items, so the client stops asking
            String query = exchange.getRequestURI().getRawQuery();
            boolean laterPage = query != null && PAGE.matcher(query).find();
            String body = laterPage ? "[]" : responses.getOrDefault(exchange.getRequestURI().getPath(), "[]");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        previousHost = applicationProperties.getGitlab().getHost();
        applicationProperties.getGitlab().setHost("http://127.0.0.1:" + server.getAddress().getPort());

        transaction.executeWithoutResult(status -> {
            User user = new User();
            user.setLogin(LOGIN);
            user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
            user.setActivated(true);
            user.setEmail(LOGIN + "@example.com");
            user.setLangKey("en");
            user.setGitlabUser("jane");
            user.setGitlabOAuthToken("a-gitlab-token");
            userRepository.saveAndFlush(user);
            // Stored by earlier syncs: the personal namespace, and the group under its display name
            company(user, "jane", GitProvider.GITLAB);
            company(user, "Engineering Team", GitProvider.GITLAB);
            company(user, "jane-on-github", GitProvider.GITHUB);
        });
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        applicationProperties.getGitlab().setHost(previousHost);
        transaction.executeWithoutResult(status ->
            userRepository.findOneByLogin(LOGIN).ifPresent(user -> {
                gitCompanyRepository.deleteAll(gitCompanyRepository.findAllByUserAndGitProvider(user, GitProvider.GITLAB.getValue()));
                gitCompanyRepository.deleteAll(gitCompanyRepository.findAllByUserAndGitProvider(user, GitProvider.GITHUB.getValue()));
                userRepository.delete(user);
            })
        );
    }

    @Test
    void theGroupStoredUnderItsDisplayNameIsReplaced() {
        transaction.executeWithoutResult(status -> {
            try {
                gitlabService.getSyncedUserFromGitProvider(userRepository.findOneByLogin(LOGIN).orElseThrow());
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });

        // Reloaded in a new transaction: what the website and MCP list from now on
        transaction.executeWithoutResult(status -> {
            User user = userRepository.findOneByLogin(LOGIN).orElseThrow();
            Map<String, List<String>> gitlab = gitCompanyRepository
                .findAllByUserAndGitProvider(user, GitProvider.GITLAB.getValue())
                .stream()
                .collect(Collectors.toMap(GitCompany::getName, company -> new ArrayList<>(company.getGitProjects())));
            assertThat(gitlab).containsOnlyKeys("jane", "engineering-team");
            assertThat(gitlab.get("jane")).containsExactly("notes");
            assertThat(gitlab.get("engineering-team")).containsExactly("shop");
            assertThat(gitCompanyRepository.findAllByUserAndGitProvider(user, GitProvider.GITHUB.getValue()))
                .extracting(GitCompany::getName)
                .containsExactly("jane-on-github");
        });
    }

    private void company(User user, String name, GitProvider provider) {
        GitCompany company = new GitCompany();
        company.setName(name);
        company.setUser(user);
        company.setGitProvider(provider.getValue());
        company.setGitProjects(new ArrayList<>());
        gitCompanyRepository.saveAndFlush(company);
    }
}
