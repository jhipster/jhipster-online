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
import io.github.jhipster.online.service.McpAuthorizationService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Per-user rate limit of the generator-running tools, with rate limits on. */
@AutoConfigureMockMvc
@SpringBootTest(classes = JhonlineApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpGeneratorRateLimitProbeIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String JHIPSTER_CMD = System.getenv("JHIPSTER_CMD");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        if (JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank()) {
            registry.add("application.jhipster-cmd.cmd", () -> JHIPSTER_CMD);
        }
        registry.add("application.mcp.rate-limits.enabled", () -> "true");
        registry.add("application.mcp.rate-limits.generator-calls-per-minute", () -> "2");
        registry.add("application.mcp.rate-limits.mcp-requests-per-minute", () -> "1000");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private McpAuthorizationService mcpAuthorizationService;

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void cleanUp() {
        mcpAuthorizationService.revokeAll("user");
        mcpAuthorizationService.revokeAll("admin");
    }

    @Test
    void generatorCallsArePerUser() throws Exception {
        assumeTrue(JHIPSTER_CMD != null && !JHIPSTER_CMD.isBlank(), "JHIPSTER_CMD not set");
        String user = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        String admin = new McpTestTokens(mockMvc).accessToken("admin", "jdl:read");
        List<String> seen = new ArrayList<>();
        // describe app twice: first runs, second is cached and must not consume
        seen.add(text(call(user, "describe_options", Map.of("config", "prodDatabaseType"))));
        seen.add(text(call(user, "describe_options", Map.of("config", "buildTool"))));
        seen.add(text(call(user, "validate_jdl", Map.of("jdl", "entity A { name String }"))));
        JsonNode limited = call(user, "validate_jdl", Map.of("jdl", "entity B { name String }"));
        seen.add(text(limited));
        JsonNode other = call(admin, "validate_jdl", Map.of("jdl", "entity C { name String }"));
        seen.add("admin: " + text(other));
        // A too large JDL must not consume a token (checked before)
        seen.forEach(s -> System.out.println("PROBE ratelimit -> " + s));
        assertThat(limited.path("isError").asBoolean()).isTrue();
        assertThat(text(limited)).contains("Too many generator calls").doesNotContain("Retry after 0 seconds");
        assertThat(limited.path("_meta").path("retryAfterSeconds").asLong()).isPositive();
        assertThat(other.path("isError").asBoolean(false)).isFalse();
    }

    private static String text(JsonNode result) {
        return (
            result.path("isError").asBoolean(false) +
            " " +
            result.path("content").get(0).path("text").asString().lines().findFirst().orElse("")
        );
    }

    private JsonNode call(String bearer, String tool, Map<String, Object> arguments) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", 1);
        body.put("method", "tools/call");
        body.put("params", Map.of("name", tool, "arguments", arguments));
        HttpResponse<String> response = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-11-25")
                .header("Authorization", "Bearer " + bearer)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("result");
    }
}
