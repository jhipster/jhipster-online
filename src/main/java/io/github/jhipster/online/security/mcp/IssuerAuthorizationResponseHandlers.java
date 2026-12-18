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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * Authorization responses that carry the {@code iss} parameter (RFC 9207), so a client talking to several
 * authorization servers can tell which one answered. They otherwise match the default responses.
 */
public final class IssuerAuthorizationResponseHandlers {

    private IssuerAuthorizationResponseHandlers() {}

    /** Redirects to the client with {@code code}, {@code state} and {@code iss}. */
    public static class Success implements AuthenticationSuccessHandler {

        private final String issuer;

        private final RedirectStrategy redirectStrategy = new DefaultRedirectStrategy();

        public Success(String issuer) {
            this.issuer = issuer;
        }

        @Override
        public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException {
            OAuth2AuthorizationCodeRequestAuthenticationToken result = (OAuth2AuthorizationCodeRequestAuthenticationToken) authentication;
            UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(result.getRedirectUri()).queryParam(
                OAuth2ParameterNames.CODE,
                result.getAuthorizationCode().getTokenValue()
            );
            if (StringUtils.hasText(result.getState())) {
                uri.queryParam(OAuth2ParameterNames.STATE, encode(result.getState()));
            }
            uri.queryParam("iss", encode(issuer));
            redirectStrategy.sendRedirect(request, response, uri.build(true).toUriString());
        }
    }

    /** Redirects errors to the client with {@code iss}, or answers 400 when there is no redirect URI to trust. */
    public static class Failure implements AuthenticationFailureHandler {

        private final String issuer;

        private final RedirectStrategy redirectStrategy = new DefaultRedirectStrategy();

        public Failure(String issuer) {
            this.issuer = issuer;
        }

        @Override
        public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException {
            if (!(exception instanceof OAuth2AuthorizationCodeRequestAuthenticationException codeRequestException)) {
                response.sendError(HttpStatus.BAD_REQUEST.value(), HttpStatus.BAD_REQUEST.getReasonPhrase());
                return;
            }
            OAuth2Error error = codeRequestException.getError();
            OAuth2AuthorizationCodeRequestAuthenticationToken codeRequest =
                codeRequestException.getAuthorizationCodeRequestAuthentication();
            if (codeRequest == null || !StringUtils.hasText(codeRequest.getRedirectUri())) {
                response.sendError(HttpStatus.BAD_REQUEST.value(), error.toString());
                return;
            }
            UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(codeRequest.getRedirectUri()).queryParam(
                OAuth2ParameterNames.ERROR,
                error.getErrorCode()
            );
            if (StringUtils.hasText(error.getDescription())) {
                uri.queryParam(OAuth2ParameterNames.ERROR_DESCRIPTION, encode(error.getDescription()));
            }
            if (StringUtils.hasText(error.getUri())) {
                uri.queryParam(OAuth2ParameterNames.ERROR_URI, encode(error.getUri()));
            }
            if (StringUtils.hasText(codeRequest.getState())) {
                uri.queryParam(OAuth2ParameterNames.STATE, encode(codeRequest.getState()));
            }
            uri.queryParam("iss", encode(issuer));
            redirectStrategy.sendRedirect(request, response, uri.build(true).toUriString());
        }
    }

    private static String encode(String value) {
        return UriUtils.encode(value, StandardCharsets.UTF_8);
    }
}
