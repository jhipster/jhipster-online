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

import io.github.jhipster.online.JhonlineApp;
import io.github.jhipster.online.service.GenerationTaskService;
import io.github.jhipster.online.service.McpAuthorizationService;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Independent probes of the /mcp endpoint: routing edge cases, authorization, tool behaviour, skills
 * conformance. Each probe prints what it saw ("PROBE ...") so the report can quote it.
 */
@AutoConfigureMockMvc
@SpringBootTest(classes = JhonlineApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpProbeIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MODERN = "2026-07-28";
    private static final String LEGACY = "2025-11-25";
    private static final String JHIPSTER_CMD = System.getenv("JHIPSTER_CMD");
    private static final String ALL_SCOPES = "jdl:read jdl:write git:read git:write app:generate";
    static final Path TMP;

    static {
        try {
            TMP = Files.createTempDirectory("mcp-probe-tmp").toRealPath();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        if (JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank()) {
            registry.add("application.jhipster-cmd.cmd", () -> JHIPSTER_CMD);
        }
        registry.add("application.tmp-folder", TMP::toString);
        registry.add("application.github.client-id", () -> "probe-client");
        registry.add("application.github.client-secret", () -> "probe-secret");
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
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final HttpClient http = HttpClient.newHttpClient();

    private String token;

    @BeforeEach
    void authorize() throws Exception {
        token = new McpTestTokens(mockMvc).accessToken("user", ALL_SCOPES);
    }

    @AfterEach
    void cleanUp() {
        mcpAuthorizationService.revokeAll("user");
        mcpAuthorizationService.revokeAll("admin");
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.update("delete from jdl where jdl_metadata_id in (select id from jdl_metadata where name like 'Probe %')");
            jdbcTemplate.update("delete from jdl_metadata where name like 'Probe %'");
        });
    }

    // ---------------- routing ----------------

    @Test
    void legacyNotificationIsAccepted() throws Exception {
        HttpResponse<String> r = raw(
            token,
            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
            Map.of("MCP-Protocol-Version", LEGACY)
        );
        log("legacyNotification", r);
        assertThat(r.statusCode()).isEqualTo(202);
    }

    @Test
    void legacyAcceptHeaderIsCaseInsensitive() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri())
            .header("Content-Type", "application/json")
            .header("Accept", "Application/JSON, Text/Event-Stream")
            .header("Authorization", "Bearer " + token)
            .header("MCP-Protocol-Version", LEGACY)
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request("tools/list", Map.of()))))
            .build();
        HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString());
        log("legacyAcceptCase", r);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("validate_jdl");
    }

    @Test
    void modernNotificationIsAccepted() throws Exception {
        HttpResponse<String> r = raw(
            token,
            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1,\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"" +
                MODERN +
                "\"}}}",
            Map.of("MCP-Protocol-Version", MODERN, "Mcp-Method", "notifications/cancelled")
        );
        log("modernNotification", r);
        assertThat(r.statusCode()).isEqualTo(202);
    }

    @Test
    void batchCannotSaveWithReadOnlyToken() throws Exception {
        String readOnly = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        String body =
            "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"save_jdl_model\",\"arguments\":{\"name\":\"Probe batch\",\"jdl\":\"entity A {}\"}}}]";
        HttpResponse<String> legacy = raw(readOnly, body, Map.of("MCP-Protocol-Version", LEGACY));
        log("batchLegacy", legacy);
        HttpResponse<String> modern = raw(readOnly, body, Map.of("MCP-Protocol-Version", MODERN));
        log("batchModern", modern);
        assertThat(count("select count(*) from jdl_metadata where name = 'Probe batch'")).isZero();
        assertThat(legacy.statusCode()).isNotEqualTo(500);
        assertThat(modern.statusCode()).isNotEqualTo(500);
    }

    @Test
    void duplicateKeysCannotBypassScopes() throws Exception {
        String readOnly = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        String body =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"list_jdl_models\",\"arguments\":{\"name\":\"Probe dup\",\"jdl\":\"entity A {}\"},\"name\":\"save_jdl_model\"}}";
        HttpResponse<String> r = raw(readOnly, body, Map.of("MCP-Protocol-Version", LEGACY));
        log("duplicateKeys", r);
        String body2 =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"method\":\"tools/call\",\"params\":{\"name\":\"save_jdl_model\",\"arguments\":{\"name\":\"Probe dup\",\"jdl\":\"entity A {}\"}}}";
        HttpResponse<String> r2 = raw(readOnly, body2, Map.of("MCP-Protocol-Version", LEGACY));
        log("duplicateMethod", r2);
        assertThat(count("select count(*) from jdl_metadata where name = 'Probe dup'")).isZero();
    }

    @Test
    void malformedJsonGetsParseError() throws Exception {
        HttpResponse<String> legacy = raw(token, "{\"jsonrpc\":", Map.of("MCP-Protocol-Version", LEGACY));
        log("malformedLegacy", legacy);
        HttpResponse<String> modern = raw(token, "{\"jsonrpc\":", Map.of("MCP-Protocol-Version", MODERN));
        log("malformedModern", modern);
        HttpResponse<String> noType = http.send(
            HttpRequest.newBuilder(uri())
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", LEGACY)
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        log("legacyNoContentType", noType);
        assertThat(legacy.body()).doesNotContain("stackTrace");
        assertThat(modern.body()).doesNotContain("stackTrace");
        assertThat(legacy.body()).contains("-32700");
        assertThat(modern.body()).contains("-32700");
    }

    @Test
    void oversizedBodies() throws Exception {
        String big =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"pad\":\"" + "a".repeat(1024 * 1024 + 10) + "\"}}";
        HttpResponse<String> withLength = raw(token, big, Map.of("MCP-Protocol-Version", LEGACY));
        log("oversizedWithLength", withLength);
        HttpRequest chunked = HttpRequest.newBuilder(uri())
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", LEGACY)
            .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(big.getBytes(StandardCharsets.UTF_8))))
            .build();
        HttpResponse<String> chunkedResponse = http.send(chunked, HttpResponse.BodyHandlers.ofString());
        log("oversizedChunked", chunkedResponse);
        assertThat(withLength.statusCode()).isEqualTo(413);
        assertThat(chunkedResponse.statusCode()).isEqualTo(413);
    }

    @Test
    void deleteAndGetAreNotAllowed() throws Exception {
        HttpResponse<String> delete = http.send(
            HttpRequest.newBuilder(uri())
                .header("Authorization", "Bearer " + token)
                .DELETE()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        log("delete", delete);
        HttpResponse<String> get = http.send(
            HttpRequest.newBuilder(uri())
                .header("Authorization", "Bearer " + token)
                .header("Accept", "text/event-stream")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        log("getSse", get);
        assertThat(delete.statusCode()).isEqualTo(405);
        assertThat(delete.headers().firstValue("Allow")).contains("POST");
        assertThat(get.statusCode()).isEqualTo(405);
    }

    @Test
    void modernInitialize() throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", MODERN);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of("name", "probe", "version", "1"));
        params.put("_meta", meta());
        HttpResponse<String> r = post(token, MODERN, request("initialize", params), Map.of("Mcp-Method", "initialize"));
        log("modernInitialize", r);
        // Plain initialize asking for the modern version, no _meta
        Map<String, Object> plain = new LinkedHashMap<>(params);
        plain.remove("_meta");
        HttpResponse<String> r2 = post(token, null, request("initialize", plain), Map.of());
        log("initializeAskingModernVersion", r2);
        assertThat(r.statusCode()).isLessThan(500);
        assertThat(r2.statusCode()).isEqualTo(200);
    }

    @Test
    void legacyVersions() throws Exception {
        for (String version : List.of("2025-06-18", "2025-03-26", LEGACY)) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("protocolVersion", version);
            params.put("capabilities", Map.of());
            params.put("clientInfo", Map.of("name", "probe", "version", "1"));
            HttpResponse<String> init = post(token, null, request("initialize", params), Map.of());
            log("initialize " + version, init);
            JsonNode body = JSON.readTree(init.body());
            assertThat(body.path("result").path("protocolVersion").asString()).as(version).isEqualTo(version);
            HttpResponse<String> list = post(token, version, request("tools/list", Map.of()), Map.of());
            assertThat(JSON.readTree(list.body()).path("result").path("tools").size()).as(version).isEqualTo(12);
        }
    }

    @Test
    void modernWithoutHeadersOrMeta() throws Exception {
        HttpResponse<String> r = post(token, null, request("tools/list", Map.of()), Map.of());
        log("noHeadersNoMeta tools/list", r);
        // Modern header but no _meta
        HttpResponse<String> r2 = post(token, MODERN, request("tools/list", Map.of()), Map.of("Mcp-Method", "tools/list"));
        log("modernHeaderNoMeta tools/list", r2);
        // _meta but no headers
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("_meta", meta());
        HttpResponse<String> r3 = post(token, null, request("tools/list", p), Map.of());
        log("metaNoHeaders tools/list", r3);
        // Accept only application/json (allowed for stateless JSON responses)
        HttpResponse<String> r4 = http.send(
            HttpRequest.newBuilder(uri())
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("MCP-Protocol-Version", LEGACY)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request("tools/list", Map.of()))))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        log("legacyAcceptJsonOnly", r4);
        assertThat(r.statusCode()).isEqualTo(200);
    }

    // ---------------- authorization ----------------

    @Test
    void websiteJwtIsRejected() throws Exception {
        HttpResponse<String> login = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/authenticate"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"user\",\"password\":\"user\"}"))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        String jwt = JSON.readTree(login.body()).path("id_token").asString();
        assertThat(jwt).isNotBlank();
        HttpResponse<String> r = post(jwt, LEGACY, request("tools/list", Map.of()), Map.of());
        log("websiteJwt", r);
        assertThat(r.statusCode()).isEqualTo(401);
    }

    @Test
    void revokedTokenIsRejected() throws Exception {
        String t = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        assertThat(post(t, LEGACY, request("tools/list", Map.of()), Map.of()).statusCode()).isEqualTo(200);
        mcpAuthorizationService.revokeAll("user");
        HttpResponse<String> r = post(t, LEGACY, request("tools/list", Map.of()), Map.of());
        log("revoked", r);
        assertThat(r.statusCode()).isEqualTo(401);
    }

    @Test
    void scopesOverBothGenerations() throws Exception {
        String jdlRead = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        String gitRead = new McpTestTokens(mockMvc).accessToken("user", "git:read");
        Map<String, Object> saveArgs = Map.of("name", "Probe scope", "jdl", "entity A {}");
        HttpResponse<String> modernSave = modernRaw(
            jdlRead,
            "tools/call",
            Map.of("name", "save_jdl_model", "arguments", saveArgs),
            "save_jdl_model"
        );
        log("modernSaveWithJdlRead", modernSave);
        assertThat(modernSave.statusCode()).isEqualTo(403);
        assertThat(modernSave.headers().firstValue("WWW-Authenticate").orElse("")).contains("insufficient_scope").contains("jdl:write");

        HttpResponse<String> git = post(
            jdlRead,
            LEGACY,
            request("tools/call", Map.of("name", "list_git_repositories", "arguments", Map.of("provider", "github"))),
            Map.of()
        );
        log("gitWithJdlRead", git);
        assertThat(git.statusCode()).isEqualTo(403);
        assertThat(git.headers().firstValue("WWW-Authenticate").orElse("")).contains("git:read");

        HttpResponse<String> get = post(
            gitRead,
            LEGACY,
            request("tools/call", Map.of("name", "get_jdl_model", "arguments", Map.of("modelId", "x"))),
            Map.of()
        );
        log("getModelWithGitRead", get);
        assertThat(get.statusCode()).isEqualTo(403);

        // Casing variants are unknown tools, never executed
        HttpResponse<String> cased = post(
            jdlRead,
            LEGACY,
            request("tools/call", Map.of("name", "SAVE_JDL_MODEL", "arguments", saveArgs)),
            Map.of()
        );
        log("casedName", cased);
        HttpResponse<String> padded = post(
            jdlRead,
            LEGACY,
            request("tools/call", Map.of("name", "save_jdl_model ", "arguments", saveArgs)),
            Map.of()
        );
        log("paddedName", padded);
        assertThat(count("select count(*) from jdl_metadata where name = 'Probe scope'")).isZero();

        // Tools without scopes work with a git:read only token
        HttpResponse<String> task = post(
            gitRead,
            LEGACY,
            request("tools/call", Map.of("name", "get_task", "arguments", Map.of("taskId", "nope"))),
            Map.of()
        );
        assertThat(task.statusCode()).isEqualTo(200);
        HttpResponse<String> skills = modernRaw(gitRead, "skills/list", Map.of(), null);
        assertThat(skills.statusCode()).isEqualTo(200);
    }

    // ---------------- tools ----------------

    @Test
    void saveCreatePublicAndOwnership() throws Exception {
        JsonNode created = call(token, "save_jdl_model", Map.of("name", "Probe public", "jdl", "entity A {}", "public", true));
        log("createPublic", created.toString());
        assertThat(created.path("isError").asBoolean(false)).isFalse();
        String id = created.path("structuredContent").path("id").asString();
        assertThat(created.path("structuredContent").path("public").asBoolean()).isTrue();
        String owner = jdbcTemplate.queryForObject(
            "select u.login from jdl_metadata m join jhi_user u on m.user_id = u.id where m.id = ?",
            String.class,
            id
        );
        assertThat(owner).isEqualTo("user");
        // Admin cannot overwrite, cannot flip it private
        String admin = new McpTestTokens(mockMvc).accessToken("admin", ALL_SCOPES);
        JsonNode evil = call(admin, "save_jdl_model", Map.of("name", "Probe evil", "jdl", "entity X {}", "modelId", id, "public", false));
        assertThat(evil.path("isError").asBoolean()).isTrue();
        assertThat(jdbcTemplate.queryForObject("select content from jdl where jdl_metadata_id = ?", String.class, id)).isEqualTo(
            "entity A {}"
        );
        // Unknown id
        JsonNode unknown = call(token, "save_jdl_model", Map.of("name", "Probe x", "jdl", "entity X {}", "modelId", "does-not-exist"));
        assertThat(unknown.path("isError").asBoolean()).isTrue();
        // Modern: extra unknown argument, and legacy: same
        JsonNode list = modernCall(token, "list_jdl_models", Map.of());
        assertThat(list.path("isError").asBoolean(false)).as(list.toString()).isFalse();
        JsonNode get = modernCall(token, "get_jdl_model", Map.of("modelId", id));
        assertThat(get.path("isError").asBoolean(false)).as(get.toString()).isFalse();
    }

    @Test
    void gitRepositoriesWhenLinked() throws Exception {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.update("update jhi_user set github_oauth_token = 'secret-gh-token' where login = 'user'");
            jdbcTemplate.update(
                "insert into git_company (git_provider, name, user_id) values ('github', 'probe-org', (select id from jhi_user where login = 'user'))"
            );
            Long companyId = jdbcTemplate.queryForObject("select max(id) from git_company where name = 'probe-org'", Long.class);
            jdbcTemplate.update("insert into git_project (git_company_id, git_projects) values (?, 'repo-b')", companyId);
            jdbcTemplate.update("insert into git_project (git_company_id, git_projects) values (?, 'Repo-a')", companyId);
        });
        try {
            for (boolean modern : List.of(false, true)) {
                JsonNode orgs = modern
                    ? modernCall(token, "list_git_repositories", Map.of("provider", "github"))
                    : call(token, "list_git_repositories", Map.of("provider", "github"));
                log("gitOrgs modern=" + modern, orgs.toString());
                assertThat(orgs.path("isError").asBoolean(false)).as(orgs.toString()).isFalse();
                assertThat(orgs.toString()).doesNotContain("secret-gh-token");
                JsonNode repos = modern
                    ? modernCall(token, "list_git_repositories", Map.of("provider", "github", "organization", "probe-org"))
                    : call(token, "list_git_repositories", Map.of("provider", "github", "organization", "probe-org"));
                log("gitRepos modern=" + modern, repos.toString());
                assertThat(repos.path("isError").asBoolean(false)).as(repos.toString()).isFalse();
                assertThat(repos.path("structuredContent").path("repositories").toString()).contains("Repo-a", "repo-b");
            }
            // gitlab: not configured here -> error, not a crash
            JsonNode gitlab = call(token, "list_git_repositories", Map.of("provider", "gitlab"));
            log("gitlab", gitlab.toString());
        } finally {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbcTemplate.update(
                    "delete from git_project where git_company_id in (select id from git_company where name = 'probe-org')"
                );
                jdbcTemplate.update("delete from git_company where name = 'probe-org'");
                jdbcTemplate.update("update jhi_user set github_oauth_token = null where login = 'user'");
            });
        }
    }

    @Test
    void getTaskWithResultAndFinishedDate() throws Exception {
        String id = UUID.randomUUID().toString();
        generationTaskService.create(id, "user", "mcp-it");
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(s ->
                jdbcTemplate.update(
                    "update generation_task set status = 'SUCCEEDED', result = '{\"url\":\"https://x\"}', finished_date = created_date where id = ?",
                    id
                )
            );
            JsonNode modern = modernCall(token, "get_task", Map.of("taskId", id));
            log("getTaskModern", modern.toString());
            assertThat(modern.path("isError").asBoolean(false)).as(modern.toString()).isFalse();
            JsonNode legacy = call(token, "get_task", Map.of("taskId", id));
            assertThat(legacy.path("isError").asBoolean(false)).as(legacy.toString()).isFalse();
        } finally {
            new TransactionTemplate(transactionManager).executeWithoutResult(s ->
                jdbcTemplate.update("delete from generation_task where id = ?", id)
            );
        }
    }

    // ---------------- generator ----------------

    @Test
    void validateJdlProbes() throws Exception {
        assumeTrue(JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank(), "JHIPSTER_CMD not set");
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("syntax", "entity Book { title Strin required }");
        cases.put(
            "unknownOption",
            "application { config { baseName shop, prodDatabaseType nosuchdb } entities * }\nentity A { name String }"
        );
        cases.put(
            "blueprint",
            "application { config { baseName shop, blueprints [generator-jhipster-nodejs] } entities * }\nentity A { name String }"
        );
        cases.put("baseNameTraversal", "application { config { baseName \"../../escape\" } }");
        cases.put(
            "deployment",
            "application { config { baseName shop } }\ndeployment { deploymentType docker-compose appsFolders [shop] dockerRepositoryName \"x\" }"
        );
        cases.put("relationshipToUndeclared", "entity A { name String }\nrelationship ManyToOne { A{b} to B }");
        cases.put("commentedAppBlock", "/*\napplication {\n*/\nentity A { name String }");
        cases.put(
            "unlistedEntity",
            "application { config { baseName shop } entities A }\nentity A { name String }\nentity B { name String }"
        );
        cases.put("reservedName", "entity Class { name String }");
        cases.put("oneLineApplication", "entity A { name String } application { config { baseName shop } entities * }");
        cases.put("javadocMentioningApplication", "/**\n application {\n */\nentity A { name String }");
        for (Map.Entry<String, String> c : cases.entrySet()) {
            JsonNode r = call(token, "validate_jdl", Map.of("jdl", c.getValue()));
            log("validate " + c.getKey(), r.toString());
            assertThat(r.toString()).as(c.getKey()).doesNotContain(TMP.toString()).doesNotContain("/root/").doesNotContain("node_modules");
        }
        assertThat(Files.exists(TMP.getParent().resolve("escape"))).isFalse();
        JsonNode oneLine = call(token, "validate_jdl", Map.of("jdl", cases.get("oneLineApplication")));
        JsonNode javadoc = call(token, "validate_jdl", Map.of("jdl", cases.get("javadocMentioningApplication")));
        // Provider casing: the schema enum says github|gitlab
        JsonNode cased = call(token, "list_git_repositories", Map.of("provider", "GitHub"));
        log("legacy provider GitHub", cased.toString());
        JsonNode casedModern = modernCall(token, "list_git_repositories", Map.of("provider", "GitHub"));
        log("modern provider GitHub", casedModern.toString());
        assertThat(javadoc.path("structuredContent").path("valid").asBoolean()).as("valid entity-only JDL with a doc comment").isTrue();
        assertThat(oneLine.path("structuredContent").path("applications").size()).as("application block on one line").isEqualTo(1);
        // The skills' own reference files must validate
        for (String ref : List.of("skill://jhipster/jdl/references/example.jdl", "skill://jhipster/jdl/references/microservices.jdl")) {
            String text = legacy(token, "resources/read", Map.of("uri", ref)).path("contents").get(0).path("text").asString();
            JsonNode r = modernCall(token, "validate_jdl", Map.of("jdl", text));
            log("validate " + ref, r.path("structuredContent").toString());
            assertThat(r.path("structuredContent").path("valid").asBoolean()).as(r.toString()).isTrue();
        }
        // Size: just over 256 KB in bytes, under it in characters
        String multibyte = "/* " + "é".repeat(140_000) + " */\nentity A { name String }";
        JsonNode big = call(token, "validate_jdl", Map.of("jdl", multibyte));
        log("validate multibyte 280KB", big.path("content").toString());
        assertThat(big.path("isError").asBoolean()).isTrue();
        assertLeftoversGone();
    }

    @Test
    void concurrentValidations() throws Exception {
        assumeTrue(JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank(), "JHIPSTER_CMD not set");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<String>> futures = new ArrayList<>();
        long start = System.currentTimeMillis();
        try {
            for (int i = 0; i < 8; i++) {
                int n = i;
                futures.add(
                    pool.submit(
                        (Callable<String>) () -> {
                            long s = System.currentTimeMillis();
                            JsonNode r = call(token, "validate_jdl", Map.of("jdl", "entity A" + n + " { name String }"));
                            return (
                                System.currentTimeMillis() -
                                s +
                                "ms " +
                                r.path("isError").asBoolean(false) +
                                " " +
                                r.path("content").get(0).path("text").asString()
                            );
                        }
                    )
                );
            }
            for (Future<String> f : futures) {
                log("concurrent", f.get());
            }
        } finally {
            pool.shutdownNow();
        }
        log("concurrent total", System.currentTimeMillis() - start + "ms");
        assertLeftoversGone();
    }

    @Test
    void describeProbes() throws Exception {
        assumeTrue(JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank(), "JHIPSTER_CMD not set");
        for (String g : List.of(
            "spring-boot",
            "ci-cd",
            "docker-compose",
            "server",
            "jdl",
            "spring-boot:bootstrap",
            "foo:bar",
            "a".repeat(41)
        )) {
            long s = System.currentTimeMillis();
            JsonNode r = modernCall(token, "describe_options", Map.of("generator", g));
            log(
                "describe " + g,
                System.currentTimeMillis() -
                    s +
                    "ms isError=" +
                    r.path("isError").asBoolean(false) +
                    " " +
                    r.path("content").get(0).path("text").asString().lines().findFirst().orElse("")
            );
            assertThat(r.toString()).doesNotContain(TMP.toString()).doesNotContain("/root/");
        }
        JsonNode one = modernCall(token, "describe_options", Map.of("generator", "ci-cd", "config", "ciCd"));
        log("describe ci-cd ciCd", one.toString());
        assertLeftoversGone();
    }

    private void assertLeftoversGone() throws Exception {
        List<String> left = new ArrayList<>();
        for (String sub : List.of("jhipster/jdl-validation", "jhipster/describe")) {
            File dir = TMP.resolve(sub).toFile();
            String[] children = dir.list();
            if (children != null) {
                for (String child : children) {
                    left.add(sub + "/" + child);
                }
            }
        }
        log("leftovers", left.toString());
        assertThat(left).isEmpty();
    }

    // ---------------- skills ----------------

    @Test
    void skillsConformance() throws Exception {
        JsonNode list = modernResponseBody(token, "skills/list", Map.of(), null);
        for (JsonNode skill : list.path("result").path("skills")) {
            for (JsonNode file : skill.path("resources")) {
                String uri = file.path("uri").asString();
                // legacy resources/read too
                JsonNode contents = legacy(token, "resources/read", Map.of("uri", uri)).path("contents").get(0);
                byte[] bytes = contents.path("text").asString().getBytes(StandardCharsets.UTF_8);
                assertThat("sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
                    .as(uri)
                    .isEqualTo(file.path("digest").asString());
                JsonNode modernRead = modernResponseBody(token, "resources/read", Map.of("uri", uri), uri).path("result");
                assertThat(modernRead.path("ttlMs").asLong()).as(uri).isEqualTo(3_600_000L);
                assertThat(modernRead.path("cacheScope").asString()).as(uri).isEqualTo("public");
            }
        }
        // Not a skill directory, not a skill, or not the exact case: invalid params, never a read outside the catalog
        for (String uri : List.of(
            "skill://jhipster/",
            "skill://",
            "skill:/",
            "skill://jhipster/jdl/",
            "skill://nope",
            "skill://jhipster/jdl/references/example.jdl"
        )) {
            JsonNode r = modernResponseBody(token, "resources/directory/read", Map.of("uri", uri), uri);
            assertThat(r.path("error").path("code").asInt())
                .as("resources/directory/read " + uri)
                .isEqualTo(-32602);
        }
        for (String uri : List.of("skill://jhipster/jdl", "skill://jhipster/jdl/references/example.jdl", "skill://JHIPSTER/jdl/SKILL.md")) {
            JsonNode r = modernResponseBody(token, "skills/get", Map.of("uri", uri), uri);
            assertThat(r.path("error").path("code").asInt())
                .as("skills/get " + uri)
                .isEqualTo(-32602);
        }
        JsonNode cursor = modernResponseBody(token, "skills/list", Map.of("cursor", "abc"), null);
        assertThat(cursor.path("error").path("code").asInt()).as("skills/list with an unknown cursor").isEqualTo(-32602);
        JsonNode readDir = modernResponseBody(token, "resources/read", Map.of("uri", "skill://jhipster/jdl"), "skill://jhipster/jdl");
        assertThat(readDir.path("error").path("code").asInt()).as("resources/read of a directory").isEqualTo(-32602);
        JsonNode noUri = modernResponseBody(token, "skills/get", Map.of(), null);
        assertThat(noUri.path("error").path("code").asInt()).isEqualTo(-32602);
        assertThat(noUri.path("error").path("message").asString()).isEqualTo("params.uri is required");

        JsonNode dirEntries = modernResponseBody(
            token,
            "resources/directory/read",
            Map.of("uri", "skill://jhipster/jdl"),
            "skill://jhipster/jdl"
        );
        assertThat(dirEntries.path("result").path("resources").findValuesAsString("uri")).containsExactly(
            "skill://jhipster/jdl/SKILL.md",
            "skill://jhipster/jdl/references"
        );
        // Directory reads and skills/list are extensions of the current revision: the legacy endpoint does not know them
        JsonNode legacyDir = JSON.readTree(
            post(token, LEGACY, request("resources/directory/read", Map.of("uri", "skill://jhipster")), Map.of()).body()
        );
        assertThat(legacyDir.path("error").path("code").asInt()).isEqualTo(-32601);
        JsonNode legacySkills = JSON.readTree(post(token, LEGACY, request("skills/list", Map.of()), Map.of()).body());
        assertThat(legacySkills.path("error").path("code").asInt()).isEqualTo(-32601);
        JsonNode prompts = modernResponseBody(token, "prompts/list", Map.of(), null);
        assertThat(prompts.path("result").path("prompts").findValuesAsString("name")).containsExactlyInAnyOrder(
            "jdl",
            "online-ci-cd",
            "online-entities",
            "online-new-app"
        );
        JsonNode discover = modernResponseBody(token, "server/discover", Map.of(), null);
        assertThat(
            discover
                .path("result")
                .path("capabilities")
                .path("extensions")
                .path("io.modelcontextprotocol/skills")
                .path("directoryRead")
                .asBoolean()
        ).isTrue();
    }

    // ---------------- helpers ----------------

    private long count(String sql) {
        return jdbcTemplate.queryForObject(sql, Long.class);
    }

    private static void log(String what, HttpResponse<String> r) {
        System.out.println(
            "PROBE " +
                what +
                " -> " +
                r.statusCode() +
                " " +
                r.headers().map() +
                " body=" +
                (r.body() == null ? "" : r.body().substring(0, Math.min(600, r.body().length())))
        );
    }

    private static void log(String what, String text) {
        System.out.println("PROBE " + what + " -> " + (text.length() > 1500 ? text.substring(0, 1500) + "..." : text));
    }

    private URI uri() {
        return URI.create("http://localhost:" + port + "/mcp");
    }

    private HttpResponse<String> raw(String bearer, String body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri())
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        headers.forEach(request::header);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String bearer, String protocolVersion, Map<String, Object> body, Map<String, String> headers)
        throws Exception {
        Map<String, String> all = new LinkedHashMap<>(headers);
        if (protocolVersion != null) {
            all.put("MCP-Protocol-Version", protocolVersion);
        }
        return raw(bearer, JSON.writeValueAsString(body), all);
    }

    private static Map<String, Object> request(String method, Map<String, Object> params) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", 1);
        body.put("method", method);
        body.put("params", params);
        return body;
    }

    private static Map<String, Object> meta() {
        return Map.of(
            "io.modelcontextprotocol/protocolVersion",
            MODERN,
            "io.modelcontextprotocol/clientCapabilities",
            Map.of(),
            "io.modelcontextprotocol/clientInfo",
            Map.of("name", "probe", "version", "1")
        );
    }

    private HttpResponse<String> modernRaw(String bearer, String method, Map<String, Object> params, String name) throws Exception {
        Map<String, Object> withMeta = new LinkedHashMap<>(params);
        withMeta.put("_meta", meta());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Mcp-Method", method);
        if (name != null) {
            headers.put("Mcp-Name", name);
        }
        return post(bearer, MODERN, request(method, withMeta), headers);
    }

    private JsonNode modernResponseBody(String bearer, String method, Map<String, Object> params, String name) throws Exception {
        return JSON.readTree(modernRaw(bearer, method, params, name).body());
    }

    private JsonNode legacy(String bearer, String method, Map<String, Object> params) throws Exception {
        HttpResponse<String> response = post(bearer, LEGACY, request(method, params), Map.of());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.has("error")).as(response.body()).isFalse();
        return body.path("result");
    }

    private JsonNode call(String bearer, String tool, Map<String, Object> arguments) throws Exception {
        return legacy(bearer, "tools/call", Map.of("name", tool, "arguments", arguments));
    }

    private JsonNode modernCall(String bearer, String tool, Map<String, Object> arguments) throws Exception {
        JsonNode body = modernResponseBody(bearer, "tools/call", Map.of("name", tool, "arguments", arguments), tool);
        assertThat(body.has("error")).as(body.toString()).isFalse();
        return body.path("result");
    }
}
