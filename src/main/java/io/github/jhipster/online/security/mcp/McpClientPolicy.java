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

import io.github.jhipster.online.config.ApplicationProperties;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;

/**
 * The rules every MCP client follows, however it was registered (dynamic registration or a client ID metadata
 * document): PKCE, consent, rotated refresh tokens, the authorization code grant only, and the MCP scopes only.
 */
public class McpClientPolicy {

    public static final int MAX_REDIRECT_URIS = 10;

    public static final int MAX_CLIENT_NAME_LENGTH = 200;

    /** Length of the stored redirect URI list (the {@code redirect_uris} column): the URIs and their separators. */
    public static final int MAX_REDIRECT_URIS_LENGTH = 4000;

    public static final Set<String> AUTHENTICATION_METHODS = Set.of(
        ClientAuthenticationMethod.NONE.getValue(),
        ClientAuthenticationMethod.CLIENT_SECRET_BASIC.getValue(),
        ClientAuthenticationMethod.CLIENT_SECRET_POST.getValue()
    );

    public static final Set<String> GRANT_TYPES = Set.of(
        AuthorizationGrantType.AUTHORIZATION_CODE.getValue(),
        AuthorizationGrantType.REFRESH_TOKEN.getValue()
    );

    private static final Set<String> FORBIDDEN_SCHEMES = Set.of(
        "javascript",
        "data",
        "file",
        "vbscript",
        "about",
        "blob",
        "ftp",
        "ws",
        "wss"
    );

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    private final ApplicationProperties.Mcp properties;

    public McpClientPolicy(ApplicationProperties.Mcp properties) {
        this.properties = properties;
    }

    /**
     * Returns the client with the server's settings applied. The client keeps its ID, name, redirect URIs and
     * authentication methods; scopes outside the MCP scopes are dropped, and a client that asked for none gets them all.
     */
    public RegisteredClient apply(RegisteredClient client) {
        Set<String> scopes = new LinkedHashSet<>();
        client.getScopes().stream().filter(McpScopes::isKnown).forEach(scopes::add);
        if (scopes.isEmpty()) {
            scopes.addAll(McpScopes.ALL);
        }
        return RegisteredClient.from(client)
            .authorizationGrantTypes(grantTypes -> {
                grantTypes.clear();
                grantTypes.add(AuthorizationGrantType.AUTHORIZATION_CODE);
                grantTypes.add(AuthorizationGrantType.REFRESH_TOKEN);
            })
            .clientAuthenticationMethods(methods -> methods.removeIf(method -> !AUTHENTICATION_METHODS.contains(method.getValue())))
            .scopes(s -> {
                s.clear();
                s.addAll(scopes);
            })
            .postLogoutRedirectUris(Set::clear)
            .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
            .tokenSettings(
                TokenSettings.builder()
                    .accessTokenFormat(OAuth2TokenFormat.SELF_CONTAINED)
                    .accessTokenTimeToLive(properties.getAccessTokenTimeToLive())
                    .refreshTokenTimeToLive(properties.getRefreshTokenTimeToLive())
                    .reuseRefreshTokens(false)
                    .authorizationCodeTimeToLive(Duration.ofMinutes(5))
                    .build()
            )
            .build();
    }

    /**
     * Checks one redirect URI: HTTPS, HTTP on a loopback address only (native apps, RFC 8252), or a private-use
     * scheme such as {@code cursor://}. No fragment, and none of the schemes a browser could run.
     *
     * @return the reason the URI is refused, or {@code null} when it is accepted.
     */
    public static String checkRedirectUri(String redirectUri) {
        URI uri;
        try {
            uri = new URI(redirectUri);
        } catch (URISyntaxException e) {
            return "redirect_uri is not a valid URI";
        }
        if (uri.getFragment() != null) {
            return "redirect_uri must not contain a fragment";
        }
        if (uri.isOpaque()) {
            // The response parameters could not be added to it: a native app uses com.example.app:/callback
            return "redirect_uri must be hierarchical: com.example.app:/callback, not com.example.app:callback";
        }
        if (redirectUri.indexOf(',') >= 0) {
            // The stored list separates its URIs with commas: one holding a comma would come back as two
            return "redirect_uri must not contain a comma";
        }
        if (uri.getRawUserInfo() != null) {
            // https://github.com@evil.example/cb goes to evil.example: refuse it rather than show it as github.com
            return "redirect_uri must not contain user information";
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return "redirect_uri must be an absolute URI";
        }
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (FORBIDDEN_SCHEMES.contains(scheme)) {
            return "redirect_uri uses a scheme that is not allowed";
        }
        if (scheme.equals("https")) {
            return uri.getHost() == null ? "redirect_uri must have a host" : null;
        }
        if (scheme.equals("http")) {
            String host = uri.getHost();
            return host != null && LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT))
                ? null
                : "http redirect_uri is only allowed on a loopback address";
        }
        return null;
    }

    /**
     * Checks the metadata of a client, from a registration request or a client ID metadata document.
     *
     * @return the reason the metadata is refused, or {@code null} when it is accepted.
     */
    public static String checkMetadata(
        List<String> redirectUris,
        String authenticationMethod,
        List<String> grantTypes,
        List<String> responseTypes,
        String clientName
    ) {
        if (redirectUris == null || redirectUris.isEmpty()) {
            return "redirect_uris is required";
        }
        if (redirectUris.size() > MAX_REDIRECT_URIS) {
            return "at most " + MAX_REDIRECT_URIS + " redirect_uris are allowed";
        }
        for (String redirectUri : redirectUris) {
            String error = checkRedirectUri(redirectUri);
            if (error != null) {
                return error;
            }
        }
        if (String.join(",", redirectUris).length() > MAX_REDIRECT_URIS_LENGTH) {
            return "redirect_uris are longer than " + MAX_REDIRECT_URIS_LENGTH + " characters in all";
        }
        if (authenticationMethod != null && !AUTHENTICATION_METHODS.contains(authenticationMethod)) {
            return "token_endpoint_auth_method must be one of " + AUTHENTICATION_METHODS;
        }
        // Grant types this server does not offer (such as a JWT bearer grant) are ignored, not refused: the client
        // gets authorization_code and refresh_token only (see apply).
        if (grantTypes != null && !grantTypes.isEmpty() && !grantTypes.contains(AuthorizationGrantType.AUTHORIZATION_CODE.getValue())) {
            return "grant_types must include authorization_code";
        }
        if (responseTypes != null && !Set.of("code").containsAll(responseTypes)) {
            return "response_types must be code";
        }
        if (clientName != null && clientName.length() > MAX_CLIENT_NAME_LENGTH) {
            return "client_name is longer than " + MAX_CLIENT_NAME_LENGTH + " characters";
        }
        return null;
    }
}
