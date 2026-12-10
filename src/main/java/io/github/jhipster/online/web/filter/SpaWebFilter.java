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
package io.github.jhipster.online.web.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Forwards any unmapped path (except those containing a period) to the Angular client's {@code index.html}.
 * Replaces the former {@code ClientForwardController}, whose {@code /**}{@code /{path}} pattern is not
 * supported by Spring Framework 7's path matching.
 */
public class SpaWebFilter extends OncePerRequestFilter {

    private static final List<String> SERVER_PREFIXES = List.of(
        "/api",
        "/management",
        "/v3/api-docs",
        "/swagger-ui",
        "/jdl-studio",
        "/mcp",
        "/.well-known",
        "/oauth2",
        "/login",
        "/error"
    );

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        // Request URI includes the contextPath if any, removed it.
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (isClientRoute(path)) {
            request.getRequestDispatcher("/index.html").forward(request, response);
            return;
        }
        filterChain.doFilter(request, response);
    }

    static boolean isClientRoute(String path) {
        return (
            path.startsWith("/") &&
            path.length() > 1 &&
            // Only the last segment decides whether a file is asked for, as with the former /**/{path:[^\\.]*} mapping
            !path.substring(path.lastIndexOf('/') + 1).contains(".") &&
            SERVER_PREFIXES.stream().noneMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"))
        );
    }
}
