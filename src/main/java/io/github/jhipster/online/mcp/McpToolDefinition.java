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
import java.util.TreeSet;
import java.util.function.Function;

/**
 * One MCP tool, described once and served by both protocol revisions.
 *
 * @param requiredScopes OAuth scopes the access token must grant; empty when any valid token will do
 * @param readOnly whether the tool changes nothing outside Online's own database
 * @param argumentScopes scopes the access token must also grant for these arguments (for instance a
 *     repository target), on top of {@code requiredScopes}
 * @param meta the tool's {@code _meta}, such as the MCP App it renders in; null for none
 * @param openWorld whether the tool reaches services outside Online, such as GitHub or GitLab (the MCP
 *     {@code openWorldHint}); false for a tool that works only on Online's own data
 */
public record McpToolDefinition(
    String name,
    String title,
    String description,
    Map<String, Object> inputSchema,
    Map<String, Object> outputSchema,
    Set<String> requiredScopes,
    boolean readOnly,
    Handler handler,
    Function<Map<String, Object>, Set<String>> argumentScopes,
    Map<String, Object> meta,
    boolean openWorld
) {
    public McpToolDefinition {
        requiredScopes = Set.copyOf(requiredScopes);
        argumentScopes = argumentScopes == null ? arguments -> Set.of() : argumentScopes;
        meta = meta == null ? null : Map.copyOf(meta);
    }

    /** A tool that works only on Online's own data. */
    public McpToolDefinition(
        String name,
        String title,
        String description,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        Set<String> requiredScopes,
        boolean readOnly,
        Handler handler,
        Function<Map<String, Object>, Set<String>> argumentScopes,
        Map<String, Object> meta
    ) {
        this(name, title, description, inputSchema, outputSchema, requiredScopes, readOnly, handler, argumentScopes, meta, false);
    }

    /** A tool without {@code _meta}. */
    public McpToolDefinition(
        String name,
        String title,
        String description,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        Set<String> requiredScopes,
        boolean readOnly,
        Handler handler,
        Function<Map<String, Object>, Set<String>> argumentScopes
    ) {
        this(name, title, description, inputSchema, outputSchema, requiredScopes, readOnly, handler, argumentScopes, null);
    }

    /** A tool whose scopes do not depend on its arguments. */
    public McpToolDefinition(
        String name,
        String title,
        String description,
        Map<String, Object> inputSchema,
        Map<String, Object> outputSchema,
        Set<String> requiredScopes,
        boolean readOnly,
        Handler handler
    ) {
        this(name, title, description, inputSchema, outputSchema, requiredScopes, readOnly, handler, null, null);
    }

    /** This tool, marked as reaching services outside Online (GitHub, GitLab). */
    public McpToolDefinition reachingOutsideOnline() {
        return new McpToolDefinition(
            name,
            title,
            description,
            inputSchema,
            outputSchema,
            requiredScopes,
            readOnly,
            handler,
            argumentScopes,
            meta,
            true
        );
    }

    /**
     * Every scope a call with these arguments needs.
     *
     * @throws IllegalArgumentException when the scopes cannot be computed from these arguments: the call is refused
     *     rather than checked against the base scopes only.
     */
    public Set<String> requiredScopes(Map<String, Object> arguments) {
        Set<String> scopes = new TreeSet<>(requiredScopes);
        try {
            scopes.addAll(argumentScopes.apply(arguments == null ? Map.of() : arguments));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("The arguments of " + name + " are not valid.", e);
        }
        return scopes;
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
