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

import io.github.jhipster.online.security.mcp.InsufficientScopeException;
import io.github.jhipster.online.security.mcp.McpAccessDeniedHandler;
import io.modelcontextprotocol.modern.McpSchema.MetaKeys;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The {@code /mcp} endpoint. It serves two MCP generations on one URL: revision 2026-07-28, stateless
 * with per-request metadata and {@code server/discover}, and the earlier revisions that open with
 * {@code initialize}, which clients such as connector setup flows still use. Each POST is read once,
 * routed to the matching transport, and replayed to it.
 *
 * <p>A {@code tools/call} whose token lacks a scope the tool needs is answered here with HTTP 403
 * {@code insufficient_scope}, so the client can ask the user for the missing scopes.
 */
public class McpEndpointServlet extends HttpServlet {

    /** Protocol revisions served by the modern transport. */
    static final Set<String> MODERN_VERSIONS = Set.of("2026-07-28");

    static final String PROTOCOL_VERSION_HEADER = "MCP-Protocol-Version";

    static final int MAX_BODY_BYTES = 1024 * 1024;

    private final HttpServlet modern;

    private final HttpServlet legacy;

    private final McpToolRegistry toolRegistry;

    private final McpAccessDeniedHandler accessDeniedHandler;

    private final ObjectMapper objectMapper;

    public McpEndpointServlet(
        HttpServlet modern,
        HttpServlet legacy,
        McpToolRegistry toolRegistry,
        McpAccessDeniedHandler accessDeniedHandler,
        ObjectMapper objectMapper
    ) {
        this.modern = modern;
        this.legacy = legacy;
        this.toolRegistry = toolRegistry;
        this.accessDeniedHandler = accessDeniedHandler;
        this.objectMapper = objectMapper;
    }

    @Override
    public void init(ServletConfig config) throws ServletException {
        super.init(config);
        modern.init(config);
        legacy.init(config);
    }

    @Override
    public void destroy() {
        modern.destroy();
        legacy.destroy();
        super.destroy();
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        if (!"POST".equals(request.getMethod())) {
            // Both revisions are served statelessly: no SSE stream to open, no session to delete.
            response.setHeader("Allow", "POST");
            response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
            return;
        }
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            response.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            return;
        }
        byte[] body = readBody(request.getInputStream());
        if (body == null) {
            response.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            return;
        }
        if (!isJson(request.getContentType())) {
            writeError(response, HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, null, -32600, "Content-Type must be application/json");
            return;
        }
        JsonNode message = parse(body);
        if (message == null) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, null, -32700, "Parse error");
            return;
        }
        if (!message.isObject()) {
            // JSON-RPC batches were removed from MCP in 2025-06-18.
            writeError(
                response,
                HttpServletResponse.SC_BAD_REQUEST,
                null,
                -32600,
                "Invalid request: send one JSON-RPC message per request"
            );
            return;
        }
        Optional<Set<String>> missingScopes = missingScopes(message);
        if (missingScopes.isPresent()) {
            accessDeniedHandler.handle(request, response, new InsufficientScopeException(missingScopes.get()));
            return;
        }
        HttpServletRequest replay = new ReplayedRequest(request, body);
        if (isModern(message, request.getHeader(PROTOCOL_VERSION_HEADER))) {
            modern.service(replay, response);
            return;
        }
        // Media types are case-insensitive (RFC 9110), and the header may come as several field lines.
        String accept = replay.getHeader("Accept");
        if (accept == null || !accept.contains("application/json") || !accept.contains("text/event-stream")) {
            writeError(
                response,
                HttpServletResponse.SC_BAD_REQUEST,
                message.get("id"),
                -32600,
                "The Accept header must list both application/json and text/event-stream"
            );
            return;
        }
        legacy.service(replay, response);
    }

    private static boolean isJson(String contentType) {
        return contentType != null && contentType.toLowerCase(java.util.Locale.ROOT).strip().startsWith("application/json");
    }

    /** A JSON-RPC error answered by this servlet, before any transport sees the request. */
    private void writeError(HttpServletResponse response, int status, JsonNode id, int code, String message) throws IOException {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", id == null || id.isNull() ? null : objectMapper.treeToValue(id, Object.class));
        body.put("error", java.util.Map.of("code", code, "message", message));
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    /**
     * Whether a message belongs to the 2026-07-28 revision: it names that revision in
     * {@code params._meta}, calls {@code server/discover}, or carries its protocol version header.
     * Everything else, {@code initialize} first, goes to the earlier revisions.
     */
    static boolean isModern(JsonNode message, String protocolVersionHeader) {
        if (message == null || !message.isObject()) {
            return false;
        }
        String method = message.path("method").asString("");
        JsonNode metaVersion = message.path("params").path("_meta").path(MetaKeys.PROTOCOL_VERSION);
        if (metaVersion.isString() && !metaVersion.asString().isBlank()) {
            return true;
        }
        if ("server/discover".equals(method)) {
            return true;
        }
        if ("initialize".equals(method)) {
            return false;
        }
        return protocolVersionHeader != null && MODERN_VERSIONS.contains(protocolVersionHeader.strip());
    }

    /** The scopes a {@code tools/call} lacks, when the tool exists and the token does not grant them all. */
    private Optional<Set<String>> missingScopes(JsonNode message) {
        if (message == null || !"tools/call".equals(message.path("method").asString(""))) {
            return Optional.empty();
        }
        String name = message.path("params").path("name").asString(null);
        Set<String> granted = McpAccessDeniedHandler.grantedScopes();
        Map<String, Object> arguments = arguments(message.path("params").path("arguments"));
        // The challenge names every scope the call needs, not only the missing ones.
        try {
            return toolRegistry
                .find(name)
                .filter(tool -> !McpToolRegistry.missingScopes(tool, arguments, granted).isEmpty())
                .map(tool -> tool.requiredScopes(arguments));
        } catch (IllegalArgumentException e) {
            // Arguments the scopes cannot be computed from: no challenge, the tool call itself is refused
            return Optional.empty();
        }
    }

    private Map<String, Object> arguments(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        try {
            return objectMapper.convertValue(node, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {});
        } catch (JacksonException e) {
            return Map.of();
        }
    }

    private JsonNode parse(byte[] body) {
        try {
            return objectMapper.readTree(body);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static byte[] readBody(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(MAX_BODY_BYTES + 1);
        return bytes.length > MAX_BODY_BYTES ? null : bytes;
    }

    /** The request with its body, already read, available again to the transport. */
    private static final class ReplayedRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        ReplayedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        /**
         * The Accept header in lower case, its field lines joined into one value (RFC 9110, 5.3): the SDK transports
         * compare media types case-sensitively.
         */
        @Override
        public String getHeader(String name) {
            if (!"Accept".equalsIgnoreCase(name)) {
                return super.getHeader(name);
            }
            java.util.List<String> lines = java.util.Collections.list(super.getHeaders(name));
            return lines.isEmpty() ? null : String.join(", ", lines).toLowerCase(Locale.ROOT);
        }

        @Override
        public java.util.Enumeration<String> getHeaders(String name) {
            if (!"Accept".equalsIgnoreCase(name)) {
                return super.getHeaders(name);
            }
            return java.util.Collections.enumeration(
                java.util.Collections.list(super.getHeaders(name))
                    .stream()
                    .map(value -> value.toLowerCase(Locale.ROOT))
                    .toList()
            );
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    throw new UnsupportedOperationException("Synchronous reads only");
                }

                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return input.read(buffer, offset, length);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            return new BufferedReader(
                new InputStreamReader(
                    new ByteArrayInputStream(body),
                    encoding == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(encoding)
                )
            );
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
