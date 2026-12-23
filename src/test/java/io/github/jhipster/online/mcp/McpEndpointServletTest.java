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

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class McpEndpointServletTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static boolean modern(String body, String header) {
        return McpEndpointServlet.isModern(JSON.readTree(body), header);
    }

    @Test
    void routesByRevision() {
        assertThat(
            modern("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-11-25\"}}", null)
        ).isFalse();
        assertThat(modern("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":{}}", null)).isTrue();
        assertThat(
            modern(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\"}}}",
                null
            )
        ).isTrue();
        assertThat(modern("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", "2025-11-25")).isFalse();
        assertThat(modern("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", "2026-07-28")).isTrue();
        assertThat(modern("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", null)).isFalse();
        assertThat(modern("[1,2]", null)).isFalse();
        assertThat(McpEndpointServlet.isModern(null, "2026-07-28")).isFalse();
    }

    @Test
    void lastLines() {
        assertThat(McpReadTools.lastLines("a\nb\nc", 2)).isEqualTo("b\nc");
        assertThat(McpReadTools.lastLines(null, 2)).isEmpty();
        assertThat(McpReadTools.lastLines("a\nb\nc\n", 2)).isEqualTo("b\nc");
    }
}
