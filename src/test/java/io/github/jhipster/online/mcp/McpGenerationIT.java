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

package io.github.jhipster.online.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.jhipster.online.JhonlineApp;
import io.github.jhipster.online.domain.GitCompany;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.service.DownloadLinkService;
import io.github.jhipster.online.service.GenerationTaskService;
import io.github.jhipster.online.service.GithubService;
import io.github.jhipster.online.service.McpAuthorizationService;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.commons.io.FileUtils;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The generation tools over real HTTP: argument and scope checks, the signed download endpoint, and (with
 * {@code JHIPSTER_CMD} set to a generator-jhipster 9.5 {@code jhipster} binary) the whole flow against local bare
 * Git repositories standing in for GitHub, whose API is mocked.
 */
@AutoConfigureMockMvc
@SpringBootTest(classes = JhonlineApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpGenerationIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String LEGACY = "2025-11-25";

    private static final String JHIPSTER_CMD = System.getenv("JHIPSTER_CMD");

    private static final String ALL_SCOPES = "jdl:read jdl:write git:read git:write app:generate";

    private static final String ORGANIZATION = "acme";

    private static final Path GIT_ROOT;

    static {
        try {
            GIT_ROOT = Files.createTempDirectory("mcp-git");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        if (JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank()) {
            registry.add("application.jhipster-cmd.cmd", () -> JHIPSTER_CMD);
        }
        registry.add("application.github.host", () -> GIT_ROOT.toUri().toString().replaceAll("/$", ""));
    }

    @AfterAll
    static void deleteGitRoot() {
        FileUtils.deleteQuietly(GIT_ROOT.toFile());
    }

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private McpAuthorizationService mcpAuthorizationService;

    @Autowired
    private GenerationTaskService generationTaskService;

    @Autowired
    private DownloadLinkService downloadLinkService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private GitCompanyRepository gitCompanyRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private GithubService githubService;

    private final HttpClient http = HttpClient.newHttpClient();

    private String token;

    @BeforeEach
    void setUp() throws Exception {
        token = new McpTestTokens(mockMvc).accessToken("user", ALL_SCOPES);
        when(githubService.isEnabled()).thenReturn(true);
        when(githubService.getHost()).thenReturn("https://github.test");
        linkGithub("gh-user", "ghp_testtoken123456");
    }

    @AfterEach
    void cleanUp() {
        mcpAuthorizationService.revokeAll("user");
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            User user = userRepository.findOneByLogin("user").orElseThrow();
            user.setGithubOAuthToken(null);
            user.setGithubUser(null);
            userRepository.save(user);
        });
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.update(
                "delete from git_project where git_company_id in (select id from git_company where name = ?)",
                ORGANIZATION
            );
            jdbcTemplate.update("delete from git_company where name = ?", ORGANIZATION);
            jdbcTemplate.update(
                "delete from generation_task where user_login = 'user' and tool in ('create_app', 'apply_jdl_to_repo', 'add_ci_cd', 'mcp-it')"
            );
        });
    }

    // --- arguments and scopes (no generator needed) ---

    @Test
    void repositoryTargetNeedsGitWrite() throws Exception {
        String generateOnly = new McpTestTokens(mockMvc).accessToken("user", "app:generate");
        HttpResponse<String> response = post(
            generateOnly,
            request(
                "create_app",
                Map.of("yoRc", "{}", "target", "repository", "provider", "github", "organization", ORGANIZATION, "repository", "x")
            )
        );
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("WWW-Authenticate").orElse("")).contains("git:write").contains("app:generate");
        // A download needs app:generate only: this call reaches the tool, which rejects the empty .yo-rc.json.
        JsonNode download = call(generateOnly, "create_app", Map.of("yoRc", "{}"));
        assertThat(download.path("isError").asBoolean()).isTrue();
        assertThat(text(download)).contains("generator-jhipster");
    }

    @Test
    void savedModelNeedsJdlRead() throws Exception {
        String gitOnly = new McpTestTokens(mockMvc).accessToken("user", "git:write app:generate");
        HttpResponse<String> response = post(
            gitOnly,
            request(
                "apply_jdl_to_repo",
                Map.of("provider", "github", "organization", ORGANIZATION, "repository", "shop", "modelId", "whatever")
            )
        );
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("WWW-Authenticate").orElse("")).contains("jdl:read");
    }

    @Test
    void argumentErrorsAreToolErrors() throws Exception {
        Map<String, Map<String, Object>> cases = new LinkedHashMap<>();
        cases.put("Give either jdl or yoRc", Map.of("jdl", "entity A {}", "yoRc", "{}"));
        cases.put("not valid JSON", Map.of("yoRc", "{"));
        cases.put("baseName", Map.of("yoRc", "{\"generator-jhipster\": {\"baseName\": \"../x\"}}"));
        cases.put(
            "repository is required",
            Map.of("yoRc", "{}", "target", "repository", "provider", "github", "organization", ORGANIZATION, "repository", "../x")
        );
        cases.put(
            "organization is required",
            Map.of("yoRc", "{}", "target", "repository", "provider", "github", "organization", "a/../b", "repository", "x")
        );
        cases.put(
            "is not linked",
            Map.of("yoRc", "{}", "target", "repository", "provider", "github", "organization", "someone-else", "repository", "x")
        );
        cases.put("go with target repository", Map.of("yoRc", "{}", "provider", "github"));
        for (Map.Entry<String, Map<String, Object>> entry : cases.entrySet()) {
            JsonNode result = call(token, "create_app", entry.getValue());
            assertThat(result.path("isError").asBoolean()).as(entry.getKey()).isTrue();
            assertThat(text(result)).as(entry.getKey()).contains(entry.getKey());
        }
        JsonNode ciCd = call(
            token,
            "add_ci_cd",
            Map.of("provider", "github", "organization", ORGANIZATION, "repository", "x", "tool", "bamboo")
        );
        assertThat(ciCd.path("isError").asBoolean()).isTrue();
        assertThat(text(ciCd)).contains("tool");
        JsonNode both = call(
            token,
            "apply_jdl_to_repo",
            Map.of("provider", "github", "organization", ORGANIZATION, "repository", "x", "jdl", "entity A {}", "modelId", "y")
        );
        assertThat(text(both)).contains("Give either jdl or modelId");
        assertThat(countTasks()).isZero();
    }

    @Test
    void noLinkedAccount() throws Exception {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            User user = userRepository.findOneByLogin("user").orElseThrow();
            user.setGithubOAuthToken(null);
            userRepository.save(user);
        });
        JsonNode result = call(
            token,
            "add_ci_cd",
            Map.of("provider", "github", "organization", ORGANIZATION, "repository", "shop", "tool", "github")
        );
        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result)).contains("No GitHub account is linked");
    }

    // --- download endpoint ---

    @Test
    void downloadNeedsAValidSignature() throws Exception {
        String id = UUID.randomUUID().toString();
        generationTaskService.create(id, "user", "mcp-it");
        generationTaskService.markSucceeded(id, Map.of());
        File zip = new File(System.getProperty("java.io.tmpdir"), "jhipster/applications/" + id + ".zip");
        File folder = new File(zip.getParentFile(), "mcp-it-" + id);
        try {
            FileUtils.forceMkdir(folder);
            Files.writeString(folder.toPath().resolve(".yo-rc.json"), "{}");
            org.zeroturnaround.zip.ZipUtil.pack(folder, zip);
            String url = downloadLinkService.create(id, "user").url();
            String local = localUrl(url);
            assertThat(get(local).statusCode()).isEqualTo(200);
            assertThat(get(local.replaceAll("signature=[^&]+", "signature=AAAA")).statusCode()).isEqualTo(404);
            assertThat(get(local.replaceAll("expires=\\d+", "expires=99999999999")).statusCode()).isEqualTo(404);
            assertThat(get(local.replace(id, UUID.randomUUID().toString())).statusCode()).isEqualTo(404);
            // A link signed for another user does not open this user's task.
            assertThat(get(localUrl(downloadLinkService.create(id, "admin").url())).statusCode()).isEqualTo(404);
            // Once the owner's login changes, a link made before no longer opens the task, on purpose.
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                jdbcTemplate.update("update generation_task set user_login = ? where id = ?", "renamed-user", id)
            );
            assertThat(get(local).statusCode()).isEqualTo(404);
        } finally {
            FileUtils.deleteQuietly(zip);
            FileUtils.deleteQuietly(folder);
        }
    }

    // --- the whole flow, with the generator ---

    @Test
    void downloadFromYoRc() throws Exception {
        assumeGenerator();
        JsonNode started = call(
            token,
            "create_app",
            Map.of(
                "yoRc",
                "{\"generator-jhipster\": {\"baseName\": \"zipped\", \"applicationType\": \"monolith\", \"clientFramework\": \"no\", " +
                    "\"packageName\": \"com.example.zipped\", \"buildTool\": \"maven\"}, \"other\": {\"ignored\": true}}"
            )
        );
        assertThat(started.path("isError").asBoolean(false)).as(started.toString()).isFalse();
        JsonNode task = waitFor(started.path("structuredContent").path("taskId").asString());
        assertThat(task.path("status").asString()).as(task.toString()).isEqualTo("succeeded");
        String url = task.path("result").path("downloadUrl").asString();
        assertThat(task.path("result").path("expiresAt").asString()).isNotBlank();
        HttpResponse<byte[]> response = http.send(
            HttpRequest.newBuilder(URI.create(localUrl(url)))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofByteArray()
        );
        assertThat(response.statusCode()).isEqualTo(200);
        List<String> entries = zipEntries(response.body());
        assertThat(entries).contains(".yo-rc.json", "pom.xml");
        assertThat(entries).noneMatch(entry -> entry.contains(".jhipster-online-tmp"));
    }

    @Test
    void createAppThenApplyJdlThenAddCiCd() throws Exception {
        assumeGenerator();
        File bare = GIT_ROOT.resolve(ORGANIZATION).resolve("shop.git").toFile();
        Git.init().setBare(true).setDirectory(bare).setInitialBranch("main").call().close();
        when(githubService.createRepository(any(User.class), eq(ORGANIZATION), eq("shop"), anyBoolean())).thenReturn(
            "https://github.test/acme/shop"
        );
        when(
            githubService.createPullRequest(any(User.class), eq(ORGANIZATION), eq("shop"), anyString(), anyString(), anyString())
        ).thenReturn(7);

        // 1. A new application in a new repository.
        String jdl = """
        application {
          config {
            baseName shop
            applicationType monolith
            packageName com.example.shop
            clientFramework no
            buildTool maven
          }
          entities *
        }
        entity Product { name String required }
        """;
        JsonNode created = call(
            token,
            "create_app",
            Map.of("jdl", jdl, "target", "repository", "provider", "github", "organization", ORGANIZATION, "repository", "shop")
        );
        assertThat(created.path("isError").asBoolean(false)).as(created.toString()).isFalse();
        JsonNode task = waitFor(created.path("structuredContent").path("taskId").asString());
        assertThat(task.path("status").asString()).as(task.toString()).isEqualTo("succeeded");
        assertThat(task.path("result").path("repositoryUrl").asString()).isEqualTo("https://github.test/acme/shop");
        verify(githubService).createRepository(any(User.class), eq(ORGANIZATION), eq("shop"), eq(true));
        // GitHub makes the first pushed branch the default one; a bare repository needs HEAD set by hand.
        String defaultBranch = branches(bare).get(0);
        try (Git git = Git.open(bare)) {
            git.getRepository()
                .updateRef(org.eclipse.jgit.lib.Constants.HEAD)
                .link("refs/heads/" + defaultBranch);
        }
        assertThat(files(bare, defaultBranch)).contains(".yo-rc.json", ".jhipster/Product.json", "app.jdl");

        // 2. A new entity, through a pull request.
        JsonNode applied = call(
            token,
            "apply_jdl_to_repo",
            Map.of(
                "provider",
                "github",
                "organization",
                ORGANIZATION,
                "repository",
                "shop",
                "jdl",
                "entity Product { name String required }\nentity Basket { total Integer }\nrelationship ManyToOne { Basket{product} to Product }"
            )
        );
        assertThat(applied.path("isError").asBoolean(false)).as(applied.toString()).isFalse();
        task = waitFor(applied.path("structuredContent").path("taskId").asString());
        assertThat(task.path("status").asString()).as(task.toString()).isEqualTo("succeeded");
        assertThat(task.path("result").path("pullRequestUrl").asString()).isEqualTo("https://github.test/acme/shop/pull/7");
        ArgumentCaptor<String> branch = ArgumentCaptor.forClass(String.class);
        verify(githubService).createPullRequest(any(User.class), eq(ORGANIZATION), eq("shop"), anyString(), branch.capture(), anyString());
        assertThat(branch.getValue()).startsWith("jhipster-online-entities-");
        assertThat(files(bare, branch.getValue())).contains("jhipster-online.jdl", ".jhipster/Basket.json");
        assertThat(files(bare, defaultBranch)).doesNotContain(".jhipster/Basket.json");

        // 3. A CI/CD pipeline, through a pull request.
        JsonNode ciCd = call(
            token,
            "add_ci_cd",
            Map.of("provider", "github", "organization", ORGANIZATION, "repository", "shop", "tool", "github")
        );
        assertThat(ciCd.path("isError").asBoolean(false)).as(ciCd.toString()).isFalse();
        task = waitFor(ciCd.path("structuredContent").path("taskId").asString());
        assertThat(task.path("status").asString()).as(task.toString()).isEqualTo("succeeded");
        String ciBranch = branches(bare)
            .stream()
            .filter(name -> name.startsWith("jhipster-github-"))
            .findFirst()
            .orElseThrow();
        assertThat(files(bare, ciBranch)).anyMatch(file -> file.startsWith(".github/workflows/"));
    }

    @Test
    void applyJdlRefusesARepositoryThatIsNotJhipster() throws Exception {
        assumeGenerator();
        File bare = GIT_ROOT.resolve(ORGANIZATION).resolve("plain.git").toFile();
        File work = Files.createTempDirectory("mcp-plain").toFile();
        try (Git git = Git.init().setDirectory(work).setInitialBranch("main").call()) {
            Files.writeString(work.toPath().resolve("README.md"), "plain");
            git.add().addFilepattern(".").call();
            git.commit().setMessage("init").setSign(false).setAuthor("it", "it@localhost").setCommitter("it", "it@localhost").call();
            Git.init().setBare(true).setDirectory(bare).setInitialBranch("main").call().close();
            git.push().setRemote(bare.toURI().toString()).add("main").call();
        } finally {
            FileUtils.deleteQuietly(work);
        }
        JsonNode applied = call(
            token,
            "apply_jdl_to_repo",
            Map.of("provider", "github", "organization", ORGANIZATION, "repository", "plain", "jdl", "entity Product { name String }")
        );
        assertThat(applied.path("isError").asBoolean(false)).as(applied.toString()).isFalse();
        JsonNode task = waitFor(applied.path("structuredContent").path("taskId").asString());
        assertThat(task.path("status").asString()).isEqualTo("failed");
        assertThat(task.path("result").path("error").asString()).contains("is not a JHipster application");
        assertThat(task.toString()).doesNotContain("ghp_testtoken123456");
    }

    // --- helpers ---

    private void assumeGenerator() {
        assumeTrue(JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank(), "JHIPSTER_CMD not set");
    }

    private void linkGithub(String githubUser, String githubToken) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            User user = userRepository.findOneByLogin("user").orElseThrow();
            user.setGithubUser(githubUser);
            user.setGithubOAuthToken(githubToken);
            userRepository.save(user);
            GitCompany company = new GitCompany();
            company.setName(ORGANIZATION);
            company.setGitProvider("github");
            company.setUser(user);
            company.setGitProjects(new ArrayList<>(List.of("shop", "plain")));
            gitCompanyRepository.save(company);
        });
    }

    private int countTasks() {
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from generation_task where user_login = 'user' and tool in ('create_app', 'apply_jdl_to_repo', 'add_ci_cd')",
            Integer.class
        );
        return count == null ? 0 : count;
    }

    private JsonNode waitFor(String taskId) throws Exception {
        long deadline = System.currentTimeMillis() + 300_000;
        JsonNode task;
        do {
            Thread.sleep(1000);
            task = call(token, "get_task", Map.of("taskId", taskId)).path("structuredContent");
        } while (!task.path("finished").asBoolean() && System.currentTimeMillis() < deadline);
        return task;
    }

    private String localUrl(String url) {
        URI uri = URI.create(url);
        return "http://localhost:" + port + uri.getRawPath() + "?" + uri.getRawQuery();
    }

    private HttpResponse<String> get(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> zipEntries(byte[] zip) throws Exception {
        List<String> entries = new ArrayList<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                entries.add(entry.getName());
            }
        }
        return entries;
    }

    private static List<String> branches(File bare) throws Exception {
        List<String> names = new ArrayList<>();
        try (Git git = Git.open(bare)) {
            for (Ref ref : git.branchList().call()) {
                names.add(Repository.shortenRefName(ref.getName()));
            }
        }
        return names;
    }

    private static List<String> files(File bare, String branch) throws Exception {
        List<String> files = new ArrayList<>();
        try (Git git = Git.open(bare); RevWalk walk = new RevWalk(git.getRepository())) {
            ObjectId head = git.getRepository().resolve("refs/heads/" + branch);
            try (TreeWalk tree = new TreeWalk(git.getRepository())) {
                tree.addTree(walk.parseCommit(head).getTree());
                tree.setRecursive(true);
                while (tree.next()) {
                    files.add(tree.getPathString());
                }
            }
        }
        return files;
    }

    private static Map<String, Object> request(String tool, Map<String, Object> arguments) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", 1);
        body.put("method", "tools/call");
        body.put("params", Map.of("name", tool, "arguments", arguments));
        return body;
    }

    private HttpResponse<String> post(String bearer, Map<String, Object> body) throws Exception {
        return http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", "Bearer " + bearer)
                .header("MCP-Protocol-Version", LEGACY)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    private JsonNode call(String bearer, String tool, Map<String, Object> arguments) throws Exception {
        HttpResponse<String> response = post(bearer, request(tool, arguments));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.has("error")).as(response.body()).isFalse();
        return body.path("result");
    }

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asString("");
    }
}
