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
 * The per-address limits behind a load balancer that appends its own address after the client's, as the one of Google
 * App Engine flexible does ({@code X-Forwarded-For: CLIENT_IP,GLOBAL_FORWARDING_RULE_IP}), on a real Tomcat.
 */
@SpringBootTest(
    classes = JhonlineApp.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "server.forward-headers-strategy=native",
        "application.mcp.rate-limits.enabled=true",
        "application.mcp.rate-limits.authorization-requests-per-minute=3",
        "application.mcp.rate-limits.load-balancer-hops=1",
    }
)
class McpLoadBalancerAddressIT {

    /** A public address that is not a trusted proxy, like the forwarding rule address. */
    private static final String FORWARDING_RULE = "34.120.10.20";

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void eachClientBehindTheLoadBalancerHasItsOwnLimit() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(tokenRequest("203.0.113.30, " + FORWARDING_RULE)).isNotEqualTo(429);
        }
        assertThat(tokenRequest("203.0.113.30, " + FORWARDING_RULE)).isEqualTo(429);
        assertThat(tokenRequest("203.0.113.31, " + FORWARDING_RULE)).isNotEqualTo(429);
    }

    @Test
    void addressesAddedByTheClientAreIgnored() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(tokenRequest("198.51.100." + i + ", 203.0.113.40, " + FORWARDING_RULE)).isNotEqualTo(429);
        }
        assertThat(tokenRequest("198.51.100.99, 203.0.113.40, " + FORWARDING_RULE)).isEqualTo(429);
    }

    private int tokenRequest(String forwardedFor) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/oauth2/token"))
            .header("X-Forwarded-For", forwardedFor)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("grant_type=refresh_token"))
            .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
