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

import io.github.jhipster.online.service.RateLimitService;
import io.github.jhipster.online.service.RateLimitService.RateLimitExceededException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Answers 429 with {@code Retry-After} once a rate limit is reached.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private final Function<HttpServletRequest, String> keyResolver;

    private final Consumer<String> limit;

    private RateLimitFilter(Function<HttpServletRequest, String> keyResolver, Consumer<String> limit) {
        this.keyResolver = keyResolver;
        this.limit = limit;
    }

    /** Limits MCP requests per authenticated user. Place it after bearer token authentication. */
    public static RateLimitFilter perUser(RateLimitService rateLimitService) {
        return new RateLimitFilter(request -> {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            return authentication != null && authentication.isAuthenticated() && !(authentication instanceof AnonymousAuthenticationToken)
                ? authentication.getName()
                : null;
        }, rateLimitService::consumeMcpRequest);
    }

    /** Limits requests to these authorization server paths per client address. */
    public static RateLimitFilter perAddress(RateLimitService rateLimitService, Set<String> paths) {
        return new RateLimitFilter(
            request ->
                paths.contains(request.getRequestURI().substring(request.getContextPath().length())) ? request.getRemoteAddr() : null,
            rateLimitService::consumeAuthorizationRequest
        );
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        String key = keyResolver.apply(request);
        if (key != null) {
            try {
                limit.accept(key);
            } catch (RateLimitExceededException e) {
                writeTooManyRequests(response, e);
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    public static void writeTooManyRequests(HttpServletResponse response, RateLimitExceededException e) throws IOException {
        response.setStatus(429);
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"error\":\"rate_limited\",\"error_description\":\"" + e.getMessage() + "\"}");
    }
}
