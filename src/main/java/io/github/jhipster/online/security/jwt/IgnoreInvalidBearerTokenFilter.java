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
package io.github.jhipster.online.security.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps the website's behavior from before the Spring Boot 4 upgrade: a request whose bearer token is invalid or
 * expired is handled as an anonymous request (public endpoints still answer, protected ones answer 401), instead of
 * failing at the resource server. The Angular client keeps an expired token in local storage until it sees a 401, so
 * failing every request on it would lock users out of the login page.
 */
public class IgnoreInvalidBearerTokenFilter extends OncePerRequestFilter {

    private final JwtDecoder jwtDecoder;

    private final BearerTokenResolver bearerTokenResolver = new DefaultBearerTokenResolver();

    public IgnoreInvalidBearerTokenFilter(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        String token;
        try {
            token = bearerTokenResolver.resolve(request);
        } catch (RuntimeException e) {
            filterChain.doFilter(new WithoutAuthorizationHeader(request), response);
            return;
        }
        if (token != null && !isValid(token)) {
            filterChain.doFilter(new WithoutAuthorizationHeader(request), response);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean isValid(String token) {
        try {
            jwtDecoder.decode(token);
            return true;
        } catch (JwtException e) {
            return false;
        }
    }

    private static final class WithoutAuthorizationHeader extends HttpServletRequestWrapper {

        WithoutAuthorizationHeader(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            return Collections.enumeration(
                Collections.list(super.getHeaderNames())
                    .stream()
                    .filter(n -> !HttpHeaders.AUTHORIZATION.equalsIgnoreCase(n))
                    .toList()
            );
        }
    }
}
