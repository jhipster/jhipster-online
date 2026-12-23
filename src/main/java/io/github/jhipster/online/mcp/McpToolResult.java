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

/**
 * What a tool returns, independent of the MCP protocol revision: a short text for the model and, on
 * success, the structured result matching the tool's output schema.
 */
public record McpToolResult(String text, Map<String, Object> structuredContent, boolean error, Map<String, Object> meta) {
    public McpToolResult(String text, Map<String, Object> structuredContent, boolean error) {
        this(text, structuredContent, error, null);
    }

    public static McpToolResult ok(String text, Map<String, Object> structuredContent) {
        return new McpToolResult(text, structuredContent, false);
    }

    public static McpToolResult error(String text) {
        return new McpToolResult(text, null, true);
    }

    /** A rate-limit error: the result's {@code _meta.retryAfterSeconds} says when to call again. */
    public static McpToolResult retryLater(String text, long retryAfterSeconds) {
        return new McpToolResult(text, null, true, Map.of("retryAfterSeconds", retryAfterSeconds));
    }
}
