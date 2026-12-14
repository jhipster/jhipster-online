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

import io.github.jhipster.online.security.RequestPaths;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.web.authentication.AuthenticationConverter;

/**
 * Lets a public client (no secret) use the refresh token grant and revoke its own tokens. Out of the box a public
 * client can only authenticate with a PKCE code verifier, which these requests do not carry. Token introspection
 * stays closed to public clients.
 */
public final class PublicClientRefreshTokenAuthentication {

    private PublicClientRefreshTokenAuthentication() {}

    /** Marks a request to the revocation endpoint, which this converter alone sets. */
    static final String REVOCATION = PublicClientRefreshTokenAuthentication.class.getName() + ".revocation";

    /**
     * Reads {@code grant_type=refresh_token} requests, and requests to the revocation endpoint, that carry a
     * {@code client_id} and no client credentials.
     */
    public static class Converter implements AuthenticationConverter {

        private final String tokenEndpoint;

        private final String revocationEndpoint;

        public Converter(String tokenEndpoint, String revocationEndpoint) {
            this.tokenEndpoint = tokenEndpoint;
            this.revocationEndpoint = revocationEndpoint;
        }

        @Override
        public Authentication convert(HttpServletRequest request) {
            if (!HttpMethod.POST.matches(request.getMethod())) {
                return null;
            }
            String path = RequestPaths.of(request);
            boolean revocation = revocationEndpoint.equals(path);
            // A refresh at the token endpoint only: the other endpoints (introspection) stay closed to public clients
            boolean refresh =
                tokenEndpoint.equals(path) &&
                AuthorizationGrantType.REFRESH_TOKEN.getValue().equals(request.getParameter(OAuth2ParameterNames.GRANT_TYPE));
            if (!revocation && !refresh) {
                return null;
            }
            if (request.getHeader(HttpHeaders.AUTHORIZATION) != null || request.getParameter(OAuth2ParameterNames.CLIENT_SECRET) != null) {
                return null;
            }
            String[] clientIds = request.getParameterValues(OAuth2ParameterNames.CLIENT_ID);
            if (clientIds == null || clientIds.length != 1 || clientIds[0].isBlank()) {
                return null;
            }
            Map<String, Object> additionalParameters = new HashMap<>();
            request.getParameterMap().forEach((key, values) -> {
                if (!key.equals(OAuth2ParameterNames.CLIENT_ID) && !key.equals(REVOCATION)) {
                    additionalParameters.put(key, values.length == 1 ? values[0] : values);
                }
            });
            if (revocation) {
                additionalParameters.put(REVOCATION, Boolean.TRUE);
            }
            return new OAuth2ClientAuthenticationToken(clientIds[0], ClientAuthenticationMethod.NONE, null, additionalParameters);
        }
    }

    /** Authenticates the public client that {@link Converter} read, if it is registered as a public client. */
    public static class Provider implements AuthenticationProvider {

        private final RegisteredClientRepository registeredClientRepository;

        public Provider(RegisteredClientRepository registeredClientRepository) {
            this.registeredClientRepository = registeredClientRepository;
        }

        @Override
        public Authentication authenticate(Authentication authentication) {
            OAuth2ClientAuthenticationToken clientAuthentication = (OAuth2ClientAuthenticationToken) authentication;
            if (!ClientAuthenticationMethod.NONE.equals(clientAuthentication.getClientAuthenticationMethod())) {
                return null;
            }
            Object grantType = clientAuthentication.getAdditionalParameters().get(OAuth2ParameterNames.GRANT_TYPE);
            boolean revocation = Boolean.TRUE.equals(clientAuthentication.getAdditionalParameters().get(REVOCATION));
            if (!revocation && !AuthorizationGrantType.REFRESH_TOKEN.getValue().equals(grantType)) {
                return null;
            }
            RegisteredClient registeredClient = registeredClientRepository.findByClientId(clientAuthentication.getPrincipal().toString());
            if (registeredClient == null || !registeredClient.getClientAuthenticationMethods().contains(ClientAuthenticationMethod.NONE)) {
                throw new OAuth2AuthenticationException(
                    new OAuth2Error(
                        OAuth2ErrorCodes.INVALID_CLIENT,
                        "Client authentication failed: " + OAuth2ParameterNames.CLIENT_ID,
                        null
                    )
                );
            }
            return new OAuth2ClientAuthenticationToken(registeredClient, ClientAuthenticationMethod.NONE, null);
        }

        @Override
        public boolean supports(Class<?> authentication) {
            return OAuth2ClientAuthenticationToken.class.isAssignableFrom(authentication);
        }
    }
}
