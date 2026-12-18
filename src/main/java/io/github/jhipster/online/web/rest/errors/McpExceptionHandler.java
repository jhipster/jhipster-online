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

package io.github.jhipster.online.web.rest.errors;

import io.github.jhipster.online.security.mcp.InsufficientScopeException;
import io.github.jhipster.online.security.mcp.McpAccessDeniedHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a missing MCP scope the way OAuth clients expect (403 and a {@code WWW-Authenticate} challenge naming the
 * scopes), instead of the problem details of {@link ExceptionTranslator}.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class McpExceptionHandler {

    private final McpAccessDeniedHandler accessDeniedHandler;

    public McpExceptionHandler(McpAccessDeniedHandler accessDeniedHandler) {
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @ExceptionHandler(InsufficientScopeException.class)
    public void handleInsufficientScope(InsufficientScopeException e, HttpServletRequest request, HttpServletResponse response) {
        accessDeniedHandler.handle(request, response, e);
    }
}
