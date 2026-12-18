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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Answers 403 with a {@code WWW-Authenticate} challenge for MCP requests. When the token lacks scopes, the challenge
 * lists every scope to ask for, the ones the token already has plus the missing ones, so the client can step up
 * without losing what it was granted.
 */
public class McpAccessDeniedHandler implements AccessDeniedHandler {

    private final String resourceMetadataUrl;

    public McpAccessDeniedHandler(String resourceMetadataUrl) {
        this.resourceMetadataUrl = resourceMetadataUrl;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException accessDeniedException) {
        String challenge;
        if (accessDeniedException instanceof InsufficientScopeException insufficientScope) {
            Set<String> scopes = new LinkedHashSet<>(grantedScopes());
            scopes.addAll(insufficientScope.getRequiredScopes());
            challenge = String.format(
                "Bearer error=\"insufficient_scope\", error_description=\"%s\", scope=\"%s\", resource_metadata=\"%s\"",
                "The access token lacks a scope this request needs",
                String.join(" ", scopes),
                resourceMetadataUrl
            );
        } else {
            // Every 403 of the MCP chain is a scope check today, so insufficient_scope is right. A future 403 for
            // another reason (an account state, an origin) must get its own error here instead of this one.
            challenge = String.format(
                "Bearer error=\"insufficient_scope\", error_description=\"%s\", resource_metadata=\"%s\"",
                "The request requires higher privileges than provided by the access token",
                resourceMetadataUrl
            );
        }
        response.addHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
        response.setStatus(HttpStatus.FORBIDDEN.value());
    }

    /** The scopes of the access token of the current request. */
    public static Set<String> grantedScopes() {
        Set<String> scopes = new LinkedHashSet<>();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            Object claim = jwt.getToken().getClaims().get("scope");
            if (claim instanceof Iterable<?> values) {
                values.forEach(value -> scopes.add(String.valueOf(value)));
            } else if (claim instanceof String value) {
                for (String s : value.split(" ")) {
                    if (!s.isBlank()) {
                        scopes.add(s);
                    }
                }
            }
        }
        return scopes;
    }

    /** Throws {@link InsufficientScopeException} unless the current token has every one of these scopes. */
    public static void requireScopes(String... required) {
        Set<String> granted = grantedScopes();
        for (String scope : required) {
            if (!granted.contains(scope)) {
                throw new InsufficientScopeException(Set.of(required));
            }
        }
    }
}
