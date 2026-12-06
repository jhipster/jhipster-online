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

import java.util.Map;
import java.util.Set;

/**
 * One MCP tool, described once and served by both protocol revisions.
 *
 * @param requiredScopes OAuth scopes the access token must grant; empty when any valid token will do
 * @param readOnly whether the tool changes nothing outside Online's own database
 */
public record McpToolDefinition(
    String name,
    String title,
    String description,
    Map<String, Object> inputSchema,
    Map<String, Object> outputSchema,
    Set<String> requiredScopes,
    boolean readOnly,
    Handler handler
) {
    public McpToolDefinition {
        requiredScopes = Set.copyOf(requiredScopes);
    }

    @FunctionalInterface
    public interface Handler {
        /**
         * Runs the tool. An {@link IllegalArgumentException} becomes a tool error that quotes its
         * message, so messages must be safe to show to the caller.
         */
        McpToolResult call(McpCaller caller, Map<String, Object> arguments);
    }
}
