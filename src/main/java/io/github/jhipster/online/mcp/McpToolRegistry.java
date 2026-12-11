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

import io.github.jhipster.online.service.RateLimitService.RateLimitExceededException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Every MCP tool, by name, and the one place a tool is invoked: it checks the caller's scopes, runs
 * the handler with the caller as the current Spring Security user, and turns exceptions into tool
 * errors.
 */
@Component
public class McpToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(McpToolRegistry.class);

    private final Map<String, McpToolDefinition> tools = new LinkedHashMap<>();

    public McpToolRegistry(List<McpToolProvider> providers) {
        for (McpToolProvider provider : providers) {
            for (McpToolDefinition tool : provider.tools()) {
                if (tools.putIfAbsent(tool.name(), tool) != null) {
                    throw new IllegalStateException("Duplicate MCP tool: " + tool.name());
                }
            }
        }
    }

    public Collection<McpToolDefinition> all() {
        return tools.values();
    }

    public Optional<McpToolDefinition> find(String name) {
        return Optional.ofNullable(name == null ? null : tools.get(name));
    }

    /** Scopes the caller lacks for this call, sorted; empty when it may make it. */
    public static Set<String> missingScopes(McpToolDefinition tool, Map<String, Object> arguments, Set<String> granted) {
        Set<String> missing = new TreeSet<>(tool.requiredScopes(arguments));
        missing.removeAll(granted);
        return missing;
    }

    public McpToolResult call(McpToolDefinition tool, McpCaller caller, Map<String, Object> arguments) {
        if (caller == null) {
            return McpToolResult.error("This tool needs an authenticated user.");
        }
        Set<String> missing;
        try {
            missing = missingScopes(tool, arguments, caller.scopes());
        } catch (IllegalArgumentException e) {
            // The scopes this call needs are unknown: refuse it
            return McpToolResult.error(e.getMessage());
        }
        if (!missing.isEmpty()) {
            // The endpoint answers HTTP 403 before a call gets here; this guards any other path.
            return McpToolResult.error(
                "Your authorization does not include the scope(s) " +
                    String.join(", ", missing) +
                    " that " +
                    tool.name() +
                    " needs. Reconnect JHipster Online and approve them."
            );
        }
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(caller.authentication());
        SecurityContextHolder.setContext(context);
        try {
            return tool.handler().call(caller, arguments == null ? Map.of() : arguments);
        } catch (RateLimitExceededException e) {
            return McpToolResult.retryLater(
                e.getMessage() + " Retry after " + e.getRetryAfterSeconds() + " seconds.",
                e.getRetryAfterSeconds()
            );
        } catch (IllegalArgumentException e) {
            return McpToolResult.error(e.getMessage());
        } catch (RuntimeException e) {
            log.error("MCP tool {} failed for user {}", tool.name(), caller.login(), e);
            return McpToolResult.error(tool.name() + " failed because of a server error. Try again later.");
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
