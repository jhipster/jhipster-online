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

import io.github.jhipster.online.JhonlineApp;
import io.github.jhipster.online.service.McpAuthorizationService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

/**
 * validate_jdl against a fake generator that never ends (and starts a child process): the 60 s
 * timeout, the queue wait, the clean-up of the folder and of the processes.
 */
@AutoConfigureMockMvc
@SpringBootTest(classes = JhonlineApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpGeneratorTimeoutProbeIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final Path FAKE;
    static final Path TMP;
    static final String MARKER = "probe-sleep-marker-" + System.nanoTime();

    static {
        try {
            FAKE = Files.createTempDirectory("fake-jhipster").toRealPath();
            TMP = Files.createTempDirectory("fake-jhipster-tmp").toRealPath();
            Files.createDirectories(FAKE.resolve("node_modules"));
            Files.createDirectories(FAKE.resolve("dist/cli"));
            Files.writeString(FAKE.resolve("package.json"), "{\"name\":\"generator-jhipster\",\"version\":\"9.5.0\"}");
            Files.writeString(
                FAKE.resolve("dist/cli/jhipster.cjs"),
                "require('child_process').spawn('bash', ['-c', 'exec -a " +
                    MARKER +
                    " sleep 300'], {stdio: 'ignore'});\n" +
                    "console.log('fake generator started');\nsetTimeout(() => {}, 300000);\n"
            );
            Path bin = FAKE.resolve("jhipster");
            Files.writeString(bin, "#!/bin/bash\necho \"" + FAKE.resolve("dist") + "\"\n");
            Files.setPosixFilePermissions(bin, PosixFilePermissions.fromString("rwxr-xr-x"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("application.jhipster-cmd.cmd", () -> FAKE.resolve("jhipster").toString());
        registry.add("application.tmp-folder", TMP::toString);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private McpAuthorizationService mcpAuthorizationService;

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void cleanUp() throws Exception {
        mcpAuthorizationService.revokeAll("user");
        new ProcessBuilder("pkill", "-f", MARKER).start().waitFor();
    }

    @Test
    void timeoutAndBusy() throws Exception {
        String token = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Future<String>> futures = new ArrayList<>();
        List<String> results = new ArrayList<>();
        try {
            for (int i = 0; i < 3; i++) {
                int n = i;
                futures.add(
                    pool.submit(() -> {
                        long start = System.currentTimeMillis();
                        JsonNode r = call(token, "validate_jdl", Map.of("jdl", "entity A" + n + " { name String }"));
                        return System.currentTimeMillis() - start + "ms " + r.toString();
                    })
                );
                Thread.sleep(300);
            }
            for (Future<String> f : futures) {
                // Bounded: a stalled call fails the test instead of hanging it
                results.add(f.get(3, TimeUnit.MINUTES));
            }
        } finally {
            pool.shutdownNow();
        }
        String[] left = TMP.resolve("jhipster/jdl-validation").toFile().list();
        // "[p]robe..." matches the marker but not its own command line, nor the bash -c wrapper's: pgrep -a lists
        // ancestors on macOS, so filtering its output does not work there
        String pattern = "[" + MARKER.charAt(0) + "]" + MARKER.substring(1);
        Process ps = new ProcessBuilder("bash", "-c", "pgrep -f '" + pattern + "' || true").start();
        String orphans = new String(ps.getInputStream().readAllBytes());
        ps.waitFor();
        assertThat(results.toString()).doesNotContain(FAKE.toString()).doesNotContain(TMP.toString());
        // Two generators run at a time: two calls time out, and the one that reached the queue last waits for a slot
        // and gives up. The pauses between the calls do not fix the order in which they reach the server.
        assertThat(results.stream().filter(r -> r.contains("took too long")))
            .as(results.toString())
            .hasSize(2);
        assertThat(results.stream().filter(r -> r.contains("The generator is busy")))
            .as(results.toString())
            .hasSize(1);
        assertThat(left == null || left.length == 0).isTrue();
        assertThat(orphans.isBlank()).as("child processes left running after the timeout").isTrue();
    }

    @Test
    void errorsDoNotLeakPaths() throws Exception {
        // Make the working folder unusable: the tmp folder is a file
        String token = new McpTestTokens(mockMvc).accessToken("user", "jdl:read");
        JsonNode r = call(token, "describe_options", Map.of("generator", "no-such-" + (System.nanoTime() % 1000)));
        assertThat(r.toString()).doesNotContain(FAKE.toString()).doesNotContain(TMP.toString());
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
                .timeout(Duration.ofMinutes(3))
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("result");
    }
}
