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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.jhipster.online.security.mcp.McpScopes;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

class McpToolDefinitionTest {

    private final AtomicBoolean ran = new AtomicBoolean();

    /** A tool whose scope function throws on an argument of the wrong type, as a cast would. */
    private final McpToolDefinition tool = new McpToolDefinition(
        "write_thing",
        "Write a thing",
        "Writes a thing.",
        Map.of("type", "object"),
        null,
        Set.of(McpScopes.JDL_READ),
        false,
        (caller, arguments) -> {
            ran.set(true);
            return McpToolResult.ok("done", null);
        },
        arguments -> ((String) arguments.get("target")).equals("repository") ? Set.of(McpScopes.GIT_WRITE) : Set.of()
    );

    @Test
    void argumentScopesAreAddedToTheBaseScopes() {
        assertThat(tool.requiredScopes(Map.of("target", "repository"))).containsExactly(McpScopes.GIT_WRITE, McpScopes.JDL_READ);
    }

    @Test
    void aToolWorksOnOnlinesOwnDataUnlessMarked() {
        assertThat(tool.openWorld()).isFalse();
        McpToolDefinition reaching = tool.reachingOutsideOnline();
        assertThat(reaching.openWorld()).isTrue();
        assertThat(reaching.name()).isEqualTo(tool.name());
        assertThat(reaching.requiredScopes(Map.of("target", "repository"))).containsExactly(McpScopes.GIT_WRITE, McpScopes.JDL_READ);
    }

    @Test
    void scopesThatCannotBeComputedRefuseTheCall() {
        assertThatThrownBy(() -> tool.requiredScopes(Map.of("target", 42))).isInstanceOf(IllegalArgumentException.class);

        McpToolRegistry registry = new McpToolRegistry(List.of(() -> List.of(tool)));
        McpCaller caller = new McpCaller("user", Set.of(McpScopes.JDL_READ), new TestingAuthenticationToken("user", null));
        McpToolResult result = registry.call(tool, caller, Map.of("target", 42));

        assertThat(result.error()).isTrue();
        assertThat(result.text()).contains("write_thing");
        assertThat(ran).isFalse();
    }
}
