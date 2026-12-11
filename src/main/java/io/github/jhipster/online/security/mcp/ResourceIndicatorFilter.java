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

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Checks the {@code resource} parameter (RFC 8707) of authorization and token requests. This server protects one
 * resource, the MCP endpoint, and every access token it issues is for that resource; a request that names another
 * one is refused with {@code invalid_target} instead of getting a token the client would misuse.
 */
public class ResourceIndicatorFilter extends OncePerRequestFilter {

    private final String resource;

    private final Set<String> paths;

    public ResourceIndicatorFilter(String resource, Set<String> paths) {
        this.resource = normalize(resource);
        this.paths = paths;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !paths.contains(request.getRequestURI().substring(request.getContextPath().length()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        String[] resources = request.getParameterValues("resource");
        if (resources != null) {
            for (String value : resources) {
                if (!resource.equals(normalize(value))) {
                    response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setHeader("Cache-Control", "no-store");
                    response
                        .getWriter()
                        .write(
                            "{\"error\":\"invalid_target\",\"error_description\":\"This server only issues tokens for " + resource + "\"}"
                        );
                    return;
                }
            }
        }
        filterChain.doFilter(request, response);
    }

    private static String normalize(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
