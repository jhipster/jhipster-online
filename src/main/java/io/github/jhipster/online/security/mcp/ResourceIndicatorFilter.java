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
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * Checks the {@code resource} parameter (RFC 8707) of authorization and token requests. This server protects one
 * resource, the MCP endpoint, and every access token it issues is for that resource; a request that names another
 * one is refused with {@code invalid_target} instead of getting a token the client would misuse.
 */
public class ResourceIndicatorFilter extends OncePerRequestFilter {

    private final String resource;

    private final Set<String> paths;

    private final String authorizationPath;

    private final RegisteredClientRepository clients;

    private final String issuer;

    /**
     * @param authorizationPath the authorization endpoint, among {@code paths}: its errors go to the client's validated
     *     callback, as OAuth asks, instead of a JSON answer the browser would show
     */
    public ResourceIndicatorFilter(
        String resource,
        Set<String> paths,
        String authorizationPath,
        RegisteredClientRepository clients,
        String issuer
    ) {
        this.resource = normalize(resource);
        this.paths = paths;
        this.authorizationPath = authorizationPath;
        this.clients = clients;
        this.issuer = issuer;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !paths.contains(RequestPaths.of(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        String[] resources = request.getParameterValues("resource");
        if (resources != null) {
            for (String value : resources) {
                if (!resource.equals(normalize(value))) {
                    String callback = authorizationPath.equals(RequestPaths.of(request)) ? validatedCallback(request) : null;
                    if (callback != null) {
                        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(callback)
                            .queryParam(OAuth2ParameterNames.ERROR, "invalid_target")
                            .queryParam(OAuth2ParameterNames.ERROR_DESCRIPTION, encode("This server only issues tokens for " + resource));
                        String state = request.getParameter(OAuth2ParameterNames.STATE);
                        if (state != null && !state.isEmpty()) {
                            uri.queryParam(OAuth2ParameterNames.STATE, encode(state));
                        }
                        uri.queryParam("iss", encode(issuer));
                        response.sendRedirect(uri.build(true).toUriString());
                        return;
                    }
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

    /**
     * The callback to send an authorization error to: the {@code redirect_uri} of the request when the client
     * registered it, or the client's only callback when the request names none; otherwise {@code null}, and the error
     * is answered here.
     */
    private String validatedCallback(HttpServletRequest request) {
        String[] clientIds = request.getParameterValues(OAuth2ParameterNames.CLIENT_ID);
        String[] redirectUris = request.getParameterValues(OAuth2ParameterNames.REDIRECT_URI);
        if (clientIds == null || clientIds.length != 1 || (redirectUris != null && redirectUris.length != 1)) {
            return null;
        }
        RegisteredClient client = clients.findByClientId(clientIds[0]);
        if (client == null) {
            return null;
        }
        if (redirectUris == null) {
            return client.getRedirectUris().size() == 1 ? client.getRedirectUris().iterator().next() : null;
        }
        return client.getRedirectUris().contains(redirectUris[0]) ? redirectUris[0] : null;
    }

    private static String encode(String value) {
        return UriUtils.encodeQueryParam(value, StandardCharsets.UTF_8);
    }

    private static String normalize(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
