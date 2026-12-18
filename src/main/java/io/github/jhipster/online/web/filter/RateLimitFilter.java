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

import io.github.jhipster.online.security.RequestPaths;
import io.github.jhipster.online.service.RateLimitService;
import io.github.jhipster.online.service.RateLimitService.RateLimitExceededException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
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

    /**
     * Limits requests to these authorization server paths per client address.
     *
     * @param loadBalancerHops addresses a load balancer appends after the client's, see
     *     {@code application.mcp.rate-limits.load-balancer-hops}
     */
    public static RateLimitFilter perAddress(RateLimitService rateLimitService, Set<String> paths, int loadBalancerHops) {
        return new RateLimitFilter(
            request -> paths.contains(RequestPaths.of(request)) ? clientAddress(request, loadBalancerHops) : null,
            rateLimitService::consumeAuthorizationRequest
        );
    }

    /**
     * The client's address. Tomcat's RemoteIpValve has already read {@code X-Forwarded-For} from the right, up to the
     * first address that is not a trusted proxy: it gives that one as the remote address, and leaves the addresses
     * before it in the header. Behind a load balancer that appends {@code hops} addresses of its own after the client's,
     * the remote address is the load balancer's: the client is the address it appended just before them.
     */
    static String clientAddress(HttpServletRequest request, int loadBalancerHops) {
        if (loadBalancerHops <= 0) {
            return request.getRemoteAddr();
        }
        List<String> remaining = new ArrayList<>();
        java.util.Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        while (headers != null && headers.hasMoreElements()) {
            for (String address : headers.nextElement().split(",")) {
                if (!address.isBlank()) {
                    remaining.add(address.strip());
                }
            }
        }
        // The remote address is the last load balancer address; the others, if any, are the last remaining ones
        int client = remaining.size() - loadBalancerHops;
        return client >= 0 ? remaining.get(client) : request.getRemoteAddr();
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
