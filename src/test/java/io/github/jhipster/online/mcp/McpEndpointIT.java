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
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.service.GenerationTaskService;
import io.github.jhipster.online.service.McpAuthorizationService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * The {@code /mcp} endpoint over real HTTP, with tokens from the real authorization flow, in both
 * protocol generations. Tests that run the generator need {@code JHIPSTER_CMD} (a generator-jhipster
 * 9.5 {@code jhipster} binary) and are skipped without it.
 */
@AutoConfigureMockMvc
@SpringBootTest(classes = JhonlineApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpEndpointIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String MODERN = "2026-07-28";

    private static final String LEGACY = "2025-11-25";

    private static final String JHIPSTER_CMD = System.getenv("JHIPSTER_CMD");

    private static final String ALL_SCOPES = "jdl:read jdl:write git:read git:write app:generate";

    @DynamicPropertySource
    static void generator(DynamicPropertyRegistry registry) {
        if (JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank()) {
            registry.add("application.jhipster-cmd.cmd", () -> JHIPSTER_CMD);
        }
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
            jdbcTemplate.update("delete from jdl where jdl_metadata_id in (select id from jdl_metadata where name like 'Mcp it %')");
            jdbcTemplate.update("delete from jdl_metadata where name like 'Mcp it %'");
            jdbcTemplate.update("delete from generation_task where tool = 'mcp-it'");
        });
    }

    // --- transport and routing ---

    @Test
    void noTokenAnswers401WithResourceMetadata() throws Exception {
        HttpResponse<String> response = post(null, null, legacyRequest("tools/list", Map.of()), Map.of());
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate").orElse("")).contains("resource_metadata=");
    }

    @Test
    void getIsNotAllowed() throws Exception {
        HttpResponse<String> response = http.send(
            HttpRequest.newBuilder(uri())
                .header("Authorization", "Bearer " + token)
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(response.statusCode()).isEqualTo(405);
    }

    @Test
    void legacyInitializeHandshake() throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", LEGACY);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of("name", "it", "version", "1"));
        JsonNode result = legacy("initialize", params);
        assertThat(result.path("serverInfo").path("name").asString()).isEqualTo("jhipster-online");
        assertThat(result.path("capabilities").has("tools")).isTrue();
        assertThat(result.path("capabilities").has("resources")).isTrue();
        assertThat(result.path("capabilities").has("prompts")).isTrue();
        assertThat(result.path("instructions").asString()).contains("skill://jhipster/jdl/SKILL.md");
    }

    @Test
    void modernDiscoverDeclaresTheSkillsExtension() throws Exception {
        JsonNode result = modern("server/discover", Map.of(), null);
        assertThat(result.path("supportedVersions").toString()).contains(MODERN);
        JsonNode capabilities = result.path("capabilities");
        assertThat(capabilities.path("extensions").path("io.modelcontextprotocol/skills").path("directoryRead").asBoolean()).isTrue();
        assertThat(capabilities.has("resources")).isTrue();
        assertThat(capabilities.has("tools")).isTrue();
    }

    @Test
    void bothGenerationsListTheSameTools() throws Exception {
        List<String> expected = List.of(
            "validate_jdl",
            "describe_options",
            "list_jdl_models",
            "get_jdl_model",
            "save_jdl_model",
            "list_git_repositories",
            "get_task",
            // Generation is enabled in the test configuration.
            "create_app",
            "apply_jdl_to_repo",
            "add_ci_cd"
        );
        assertThat(names(legacy("tools/list", Map.of()).path("tools"))).containsExactlyInAnyOrderElementsOf(expected);
        JsonNode modernTools = modern("tools/list", Map.of(), null);
        assertThat(names(modernTools.path("tools"))).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(modernTools.path("ttlMs").asLong()).isEqualTo(3_600_000L);
        for (JsonNode tool : modernTools.path("tools")) {
            assertThat(tool.has("outputSchema")).as(tool.path("name").asString()).isTrue();
        }
    }

    // --- skills over MCP ---

    @Test
    void skillsListDigestsMatchTheServedFiles() throws Exception {
        JsonNode result = modern("skills/list", Map.of(), null);
        assertThat(result.path("cacheScope").asString()).isEqualTo("public");
        assertThat(result.path("ttlMs").asLong()).isEqualTo(3_600_000L);
        List<String> uris = new ArrayList<>();
        for (JsonNode skill : result.path("skills")) {
            String uri = skill.path("uri").asString();
            uris.add(uri);
            String[] segments = uri.substring("skill://".length()).split("/");
            assertThat(segments[segments.length - 1]).isEqualTo("SKILL.md");
            assertThat(skill.path("frontmatter").path("name").asString()).isEqualTo(segments[segments.length - 2]);
            assertThat(skill.path("frontmatter").has("allowed-tools")).isFalse();
            assertThat(skill.path("frontmatter").path("metadata").path("generator").asString()).isEqualTo("9.5.0");
            boolean hasSkillMd = false;
            for (JsonNode file : skill.path("resources")) {
                String fileUri = file.path("uri").asString();
                hasSkillMd |= fileUri.equals(uri);
                JsonNode contents = modern("resources/read", Map.of("uri", fileUri), fileUri).path("contents").get(0);
                byte[] bytes = contents.path("text").asString().getBytes(StandardCharsets.UTF_8);
                assertThat(bytes.length).as(fileUri).isEqualTo(file.path("size").asLong());
                assertThat(file.path("digest").asString())
                    .as(fileUri)
                    .isEqualTo("sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            }
            assertThat(hasSkillMd).isTrue();
        }
        assertThat(uris).containsExactlyInAnyOrder(
            "skill://jhipster/jdl/SKILL.md",
            "skill://jhipster/online-new-app/SKILL.md",
            "skill://jhipster/online-entities/SKILL.md",
            "skill://jhipster/online-ci-cd/SKILL.md"
        );
    }

    @Test
    void skillsGetAndUnknownSkill() throws Exception {
        JsonNode skill = modern("skills/get", Map.of("uri", "skill://jhipster/jdl/SKILL.md"), null).path("skill");
        assertThat(skill.path("frontmatter").path("name").asString()).isEqualTo("jdl");
        JsonNode error = modernResponse("skills/get", Map.of("uri", "skill://jhipster/nope/SKILL.md"), null).path("error");
        assertThat(error.path("code").asInt()).isEqualTo(-32602);
    }

    @Test
    void directoryRead() throws Exception {
        JsonNode root = modern("resources/directory/read", Map.of("uri", "skill://jhipster"), null).path("resources");
        assertThat(names(root)).containsExactlyInAnyOrder("jdl", "online-ci-cd", "online-entities", "online-new-app");
        for (JsonNode entry : root) {
            assertThat(entry.path("mimeType").asString()).isEqualTo("inode/directory");
            assertThat(entry.path("uri").asString()).doesNotEndWith("/");
        }
        JsonNode jdl = modern("resources/directory/read", Map.of("uri", "skill://jhipster/jdl"), null).path("resources");
        assertThat(names(jdl)).containsExactlyInAnyOrder("SKILL.md", "references");
        JsonNode references = modern("resources/directory/read", Map.of("uri", "skill://jhipster/jdl/references"), null).path("resources");
        assertThat(names(references)).contains("jdl-reference.md", "example.jdl");
        JsonNode error = modernResponse("resources/directory/read", Map.of("uri", "skill://jhipster/jdl/SKILL.md"), null).path("error");
        assertThat(error.path("code").asInt()).isEqualTo(-32602);
    }

    @Test
    void skillsAreResourcesAndPromptsForLegacyClients() throws Exception {
        JsonNode resources = legacy("resources/list", Map.of()).path("resources");
        List<String> uris = new ArrayList<>();
        resources.forEach(resource -> uris.add(resource.path("uri").asString()));
        assertThat(uris).contains("skill://jhipster/jdl/SKILL.md", "skill://jhipster/jdl/references/jdl-reference.md");
        JsonNode read = legacy("resources/read", Map.of("uri", "skill://jhipster/online-new-app/SKILL.md"));
        assertThat(read.path("contents").get(0).path("text").asString()).startsWith("---\nname: online-new-app");
        assertThat(names(legacy("prompts/list", Map.of()).path("prompts"))).contains("jdl", "online-entities");
        JsonNode prompt = legacy("prompts/get", Map.of("name", "jdl"));
        String text = prompt.path("messages").get(0).path("content").path("text").asString();
        assertThat(text).contains("validate_jdl").doesNotStartWith("---");
    }

    // --- scopes ---

    @Test
    void missingScopeAnswers403InsufficientScope() throws Exception {
        String readOnly = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        HttpResponse<String> response = post(
            readOnly,
            null,
            legacyRequest("tools/call", Map.of("name", "save_jdl_model", "arguments", Map.of("name", "Mcp it x", "jdl", "entity A {}"))),
            Map.of()
        );
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("WWW-Authenticate").orElse(""))
            .contains("error=\"insufficient_scope\"")
            .contains("jdl:write");
        // The same token may call what its scopes allow.
        JsonNode list = call(readOnly, "list_jdl_models", Map.of());
        assertThat(list.path("isError").asBoolean(false)).isFalse();
    }

    // --- tools ---

    @Test
    void saveListAndReadJdlModels() throws Exception {
        JsonNode saved = call(token, "save_jdl_model", Map.of("name", "Mcp it shop", "jdl", "entity Product { name String }"));
        assertThat(saved.path("isError").asBoolean(false)).isFalse();
        String id = saved.path("structuredContent").path("id").asString();
        assertThat(saved.path("structuredContent").path("public").asBoolean()).isFalse();
        assertThat(saved.path("structuredContent").path("created").asBoolean()).isTrue();

        JsonNode updated = call(
            token,
            "save_jdl_model",
            Map.of("name", "Mcp it shop", "jdl", "entity Product { label String }", "modelId", id)
        );
        assertThat(updated.path("structuredContent").path("created").asBoolean()).isFalse();

        JsonNode list = modernCall(token, "list_jdl_models", Map.of());
        assertThat(list.path("structuredContent").path("models").toString()).contains(id);

        JsonNode model = call(token, "get_jdl_model", Map.of("modelId", id));
        assertThat(model.path("structuredContent").path("jdl").asString()).isEqualTo("entity Product { label String }");
        assertThat(model.path("structuredContent").path("owned").asBoolean()).isTrue();

        // Another user can neither read nor overwrite a private model.
        String admin = new McpTestTokens(mockMvc).accessToken("admin", ALL_SCOPES);
        assertThat(call(admin, "get_jdl_model", Map.of("modelId", id)).path("isError").asBoolean()).isTrue();
        JsonNode overwrite = call(admin, "save_jdl_model", Map.of("name", "Mcp it evil", "jdl", "entity X {}", "modelId", id));
        assertThat(overwrite.path("isError").asBoolean()).isTrue();

        // Public: readable by others, still not writable.
        call(
            token,
            "save_jdl_model",
            Map.of("name", "Mcp it shop", "jdl", "entity Product { label String }", "modelId", id, "public", true)
        );
        JsonNode shared = call(admin, "get_jdl_model", Map.of("modelId", id));
        assertThat(shared.path("isError").asBoolean(false)).isFalse();
        assertThat(shared.path("structuredContent").path("owned").asBoolean()).isFalse();
        assertThat(
            call(admin, "save_jdl_model", Map.of("name", "Mcp it evil", "jdl", "entity X {}", "modelId", id))
                .path("isError")
                .asBoolean()
        ).isTrue();
    }

    @Test
    void saveRejectsUnsafeNames() throws Exception {
        JsonNode result = call(token, "save_jdl_model", Map.of("name", "Mcp it <script>", "jdl", "entity A {}"));
        assertThat(result.path("isError").asBoolean()).isTrue();
    }

    @Test
    void getTaskOnlyForItsOwner() throws Exception {
        String id = UUID.randomUUID().toString();
        GenerationTask task = generationTaskService.create(id, "user", "mcp-it");
        generationTaskService.appendLog(id, "line one");
        JsonNode own = modernCall(token, "get_task", Map.of("taskId", task.getId()));
        assertThat(own.path("structuredContent").path("status").asString()).isEqualTo("queued");
        assertThat(own.path("structuredContent").path("log").asString()).contains("line one");
        String admin = new McpTestTokens(mockMvc).accessToken("admin", ALL_SCOPES);
        assertThat(call(admin, "get_task", Map.of("taskId", id)).path("isError").asBoolean()).isTrue();
    }

    @Test
    void gitRepositoriesWithoutLinkedAccount() throws Exception {
        JsonNode result = call(token, "list_git_repositories", Map.of("provider", "github"));
        if (result.path("isError").asBoolean(false)) {
            // GitHub is not configured in this environment.
            assertThat(result.path("content").get(0).path("text").asString()).contains("not configured");
            return;
        }
        assertThat(result.path("structuredContent").path("linked").asBoolean()).isFalse();
        assertThat(result.path("structuredContent").path("linkUrl").asString()).endsWith("/git");
    }

    @Test
    void invalidArgumentsAreToolErrors() throws Exception {
        JsonNode result = call(token, "describe_options", Map.of("generator", "../../etc"));
        assertThat(result.path("isError").asBoolean()).isTrue();
    }

    // --- generator (needs JHIPSTER_CMD) ---

    @Test
    void validateJdl() throws Exception {
        assumeTrue(JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank(), "JHIPSTER_CMD not set");
        JsonNode valid = modernCall(
            token,
            "validate_jdl",
            Map.of(
                "jdl",
                "entity Product { name String required }\nentity Category { label String }\nrelationship ManyToOne { Product{category} to Category }"
            )
        );
        assertThat(valid.path("structuredContent").path("valid").asBoolean()).as(valid.toString()).isTrue();
        assertThat(names(valid.path("structuredContent").path("entities"))).containsExactly("Category", "Product");
        assertThat(valid.path("structuredContent").path("applications").size()).isZero();

        JsonNode app = call(
            token,
            "validate_jdl",
            Map.of(
                "jdl",
                "application { config { baseName shop, packageName com.example.shop } entities * }\nentity Product { name String }"
            )
        );
        JsonNode application = app.path("structuredContent").path("applications").get(0);
        assertThat(application.path("baseName").asString()).isEqualTo("shop");
        assertThat(names(application.path("entities"))).containsExactly("Product");

        JsonNode invalid = call(token, "validate_jdl", Map.of("jdl", "entity Book { title Strin required }"));
        assertThat(invalid.path("isError").asBoolean(false)).isFalse();
        assertThat(invalid.path("structuredContent").path("valid").asBoolean()).isFalse();
        assertThat(invalid.path("structuredContent").path("errors").toString()).contains("Strin").doesNotContain("/tmp/");
    }

    @Test
    void describeOptions() throws Exception {
        assumeTrue(JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank(), "JHIPSTER_CMD not set");
        JsonNode one = call(token, "describe_options", Map.of("config", "prodDatabaseType"));
        assertThat(one.path("isError").asBoolean(false)).as(one.toString()).isFalse();
        JsonNode config = one.path("structuredContent").path("configs").get(0);
        assertThat(config.path("name").asString()).isEqualTo("prodDatabaseType");
        assertThat(config.path("choices").toString()).contains("postgresql");
        JsonNode all = modernCall(token, "describe_options", Map.of());
        assertThat(all.path("structuredContent").path("configs").size()).isGreaterThan(50);
        assertThat(call(token, "describe_options", Map.of("config", "noSuchOption")).path("isError").asBoolean()).isTrue();
        assertThat(call(token, "describe_options", Map.of("generator", "no-such-generator")).path("isError").asBoolean()).isTrue();
    }

    // --- helpers ---

    private URI uri() {
        return URI.create("http://localhost:" + port + "/mcp");
    }

    private HttpResponse<String> post(String bearer, String protocolVersion, Map<String, Object> body, Map<String, String> headers)
        throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri())
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (protocolVersion != null) {
            request.header("MCP-Protocol-Version", protocolVersion);
        }
        headers.forEach(request::header);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Object> legacyRequest(String method, Map<String, Object> params) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", 1);
        body.put("method", method);
        body.put("params", params);
        return body;
    }

    private JsonNode legacy(String method, Map<String, Object> params) throws Exception {
        return legacy(token, method, params);
    }

    private JsonNode legacy(String bearer, String method, Map<String, Object> params) throws Exception {
        HttpResponse<String> response = post(bearer, "initialize".equals(method) ? null : LEGACY, legacyRequest(method, params), Map.of());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.has("error")).as(response.body()).isFalse();
        return body.path("result");
    }

    private JsonNode modernResponse(String bearer, String method, Map<String, Object> params, String name) throws Exception {
        Map<String, Object> withMeta = new LinkedHashMap<>(params);
        withMeta.put(
            "_meta",
            Map.of(
                "io.modelcontextprotocol/protocolVersion",
                MODERN,
                "io.modelcontextprotocol/clientCapabilities",
                Map.of(),
                "io.modelcontextprotocol/clientInfo",
                Map.of("name", "it", "version", "1")
            )
        );
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Mcp-Method", method);
        if (name != null) {
            headers.put("Mcp-Name", name);
        }
        HttpResponse<String> response = post(bearer, MODERN, legacyRequest(method, withMeta), headers);
        return JSON.readTree(response.body());
    }

    private JsonNode modernResponse(String method, Map<String, Object> params, String name) throws Exception {
        return modernResponse(token, method, params, name);
    }

    private JsonNode modern(String method, Map<String, Object> params, String name) throws Exception {
        JsonNode body = modernResponse(method, params, name);
        assertThat(body.has("error")).as(body.toString()).isFalse();
        return body.path("result");
    }

    /** A tool call over the earlier revisions. */
    private JsonNode call(String bearer, String tool, Map<String, Object> arguments) throws Exception {
        return legacy(bearer, "tools/call", Map.of("name", tool, "arguments", arguments));
    }

    /** A tool call over revision 2026-07-28. */
    private JsonNode modernCall(String bearer, String tool, Map<String, Object> arguments) throws Exception {
        JsonNode body = modernResponse(bearer, "tools/call", Map.of("name", tool, "arguments", arguments), tool);
        assertThat(body.has("error")).as(body.toString()).isFalse();
        return body.path("result");
    }

    private static List<String> names(JsonNode array) {
        List<String> names = new ArrayList<>();
        for (JsonNode node : array) {
            names.add(node.isString() ? node.asString() : node.path("name").asString());
        }
        return names;
    }
}
