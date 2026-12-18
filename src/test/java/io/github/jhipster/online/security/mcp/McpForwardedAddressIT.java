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
package io.github.jhipster.online.security.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.jhipster.online.JhonlineApp;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * The rate limits behind a proxy, on a real Tomcat with the production setting {@code forward-headers-strategy: native}:
 * Tomcat's RemoteIpValve reads {@code X-Forwarded-For} from the right and stops at the first address that is not a
 * trusted proxy, so the limits are keyed on the real client and a client cannot choose its own address.
 */
@SpringBootTest(
    classes = JhonlineApp.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "server.forward-headers-strategy=native",
        "application.mcp.rate-limits.enabled=true",
        "application.mcp.rate-limits.authorization-requests-per-minute=3",
    }
)
class McpForwardedAddressIT {

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void limitsAreKeyedOnTheForwardedClientAddress() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(tokenRequest("203.0.113.7")).isNotEqualTo(429);
        }
        assertThat(tokenRequest("203.0.113.7")).isEqualTo(429);
        // Another client behind the same proxy has its own limit
        assertThat(tokenRequest("203.0.113.8")).isNotEqualTo(429);
    }

    @Test
    void addressesAddedByTheClientAreIgnored() throws Exception {
        // The proxy appends the address it saw: whatever the client put before it, the limit stays on that address
        for (int i = 0; i < 3; i++) {
            assertThat(tokenRequest("198.51.100." + i + ", 203.0.113.20")).isNotEqualTo(429);
        }
        assertThat(tokenRequest("198.51.100.99, 203.0.113.20")).isEqualTo(429);
    }

    @Test
    void anEncodedSpellingOfTheEndpointUsesTheSameLimit() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(tokenRequest("203.0.113.50")).isNotEqualTo(429);
        }
        assertThat(tokenRequest("203.0.113.50", "/oauth2/%74oken")).isEqualTo(429);
    }

    private int tokenRequest(String forwardedFor) throws Exception {
        return tokenRequest(forwardedFor, "/oauth2/token");
    }

    private int tokenRequest(String forwardedFor, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("X-Forwarded-For", forwardedFor)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("grant_type=refresh_token"))
            .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
