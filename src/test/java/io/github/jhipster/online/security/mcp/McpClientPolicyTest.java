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

import static org.assertj.core.api.Assertions.assertThat;

import io.github.jhipster.online.config.ApplicationProperties;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

class McpClientPolicyTest {

    @Test
    void redirectUris() {
        assertThat(McpClientPolicy.checkRedirectUri("https://claude.ai/api/mcp/auth_callback")).isNull();
        assertThat(McpClientPolicy.checkRedirectUri("http://localhost:33418/callback")).isNull();
        assertThat(McpClientPolicy.checkRedirectUri("http://127.0.0.1/callback")).isNull();
        assertThat(McpClientPolicy.checkRedirectUri("http://[::1]:8080/callback")).isNull();
        assertThat(McpClientPolicy.checkRedirectUri("cursor://anysphere.cursor-retrieval/oauth/callback")).isNull();
        assertThat(McpClientPolicy.checkRedirectUri("http://example.com/callback")).isNotNull();
        assertThat(McpClientPolicy.checkRedirectUri("javascript:alert(1)")).isNotNull();
        assertThat(McpClientPolicy.checkRedirectUri("data:text/html,hi")).isNotNull();
        assertThat(McpClientPolicy.checkRedirectUri("https://example.com/cb#fragment")).isNotNull();
        assertThat(McpClientPolicy.checkRedirectUri("/relative")).isNotNull();
        // User information hides the real host: the browser goes to evil.example
        assertThat(McpClientPolicy.checkRedirectUri("https://github.com@evil.example/cb")).isNotNull();
        assertThat(McpClientPolicy.checkRedirectUri("https://user:password@claude.ai/api/mcp/auth_callback")).isNotNull();
        assertThat(McpClientPolicy.checkRedirectUri("http://claude.ai@127.0.0.1:9999/callback")).isNotNull();
        // A native callback must be hierarchical: the response parameters cannot be added to an opaque URI
        assertThat(McpClientPolicy.checkRedirectUri("com.example.app:/callback")).isNull();
        assertThat(McpClientPolicy.checkRedirectUri("com.example.app:callback")).isNotNull();
        // The stored list is comma separated
        assertThat(McpClientPolicy.checkRedirectUri("https://client.example/cb?format=a,b")).isNotNull();
    }

    @Test
    void metadata() {
        List<String> uris = List.of("https://example.com/cb");
        assertThat(McpClientPolicy.checkMetadata(uris, "none", List.of("authorization_code"), List.of("code"), "x")).isNull();
        assertThat(McpClientPolicy.checkMetadata(List.of(), null, null, null, null)).isNotNull();
        assertThat(McpClientPolicy.checkMetadata(uris, "private_key_jwt", null, null, null)).isNotNull();
        assertThat(McpClientPolicy.checkMetadata(uris, null, List.of("client_credentials"), null, null)).isNotNull();
        // A client that also lists grant types it will never use here (such as jwt-bearer) is accepted; the policy keeps
        // only authorization_code and refresh_token
        assertThat(
            McpClientPolicy.checkMetadata(
                uris,
                "none",
                List.of("authorization_code", "refresh_token", "urn:ietf:params:oauth:grant-type:jwt-bearer"),
                List.of("code"),
                "Claude"
            )
        ).isNull();
        assertThat(McpClientPolicy.checkMetadata(uris, null, List.of("refresh_token", "client_credentials"), null, null)).isNotNull();
        assertThat(McpClientPolicy.checkMetadata(uris, null, null, List.of("token"), null)).isNotNull();
        assertThat(McpClientPolicy.checkMetadata(uris, null, null, null, "x".repeat(201))).isNotNull();
        // The stored list must fit its column, separators included
        String longUri = "https://example.com/" + "a".repeat(1979);
        assertThat(McpClientPolicy.checkMetadata(List.of(longUri, longUri), null, null, null, null)).isNull();
        assertThat(McpClientPolicy.checkMetadata(List.of(longUri, longUri, "https://example.com/c"), null, null, null, null)).isNotNull();
        assertThat(McpClientPolicy.checkMetadata(List.of("https://example.com/" + "a".repeat(3981)), null, null, null, null)).isNotNull();
    }

    @Test
    void policyForcesPkceConsentRotationAndScopes() {
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        RegisteredClient client = RegisteredClient.withId("id")
            .clientId("client")
            .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .redirectUri("https://example.com/cb")
            .scope("admin")
            .build();
        RegisteredClient applied = new McpClientPolicy(properties).apply(client);
        assertThat(applied.getClientSettings().isRequireProofKey()).isTrue();
        assertThat(applied.getClientSettings().isRequireAuthorizationConsent()).isTrue();
        assertThat(applied.getTokenSettings().isReuseRefreshTokens()).isFalse();
        assertThat(applied.getTokenSettings().getAccessTokenTimeToLive()).isEqualTo(Duration.ofHours(1));
        assertThat(applied.getAuthorizationGrantTypes()).containsExactlyInAnyOrder(
            AuthorizationGrantType.AUTHORIZATION_CODE,
            AuthorizationGrantType.REFRESH_TOKEN
        );
        assertThat(applied.getScopes()).containsExactlyInAnyOrderElementsOf(McpScopes.ALL);
    }

    @Test
    void publicAddresses() throws Exception {
        assertThat(ClientMetadataDocumentFetcher.isPublic(InetAddress.getByName("8.8.8.8"))).isTrue();
        assertThat(ClientMetadataDocumentFetcher.isPublic(InetAddress.getByName("2606:4700::1111"))).isTrue();
        for (String address : List.of(
            "127.0.0.1",
            "10.1.2.3",
            "172.16.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "::1",
            "fd00::1",
            "fe80::1",
            "224.0.0.1"
        )) {
            assertThat(ClientMetadataDocumentFetcher.isPublic(InetAddress.getByName(address)))
                .as(address)
                .isFalse();
        }
    }

    @Test
    void metadataDocument() {
        ApplicationProperties.Mcp.ClientMetadata properties = new ApplicationProperties.Mcp.ClientMetadata();
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(properties);
        String clientId = "https://app.example/client.json";
        assertThat(fetcher.isMetadataUrl(clientId)).isTrue();
        assertThat(fetcher.isMetadataUrl("http://app.example/client.json")).isFalse();
        assertThat(fetcher.isMetadataUrl("abc")).isFalse();

        RegisteredClient client = fetcher.toRegisteredClient(
            clientId,
            "id",
            ("{\"client_id\":\"" + clientId + "\",\"client_name\":\"App\",\"redirect_uris\":[\"https://app.example/cb\"]}").getBytes(
                StandardCharsets.UTF_8
            )
        );
        assertThat(client.getClientName()).isEqualTo("App");
        assertThat(client.getClientAuthenticationMethods()).containsExactly(ClientAuthenticationMethod.NONE);

        for (String bad : List.of(
            "{\"client_id\":\"https://other.example/client.json\",\"redirect_uris\":[\"https://app.example/cb\"]}",
            "{\"client_id\":\"" + clientId + "\",\"redirect_uris\":[\"https://app.example/cb\"],\"client_secret\":\"s\"}",
            "{\"client_id\":\"" +
                clientId +
                "\",\"redirect_uris\":[\"https://app.example/cb\"],\"token_endpoint_auth_method\":\"client_secret_basic\"}",
            "{\"client_id\":\"" + clientId + "\"}",
            "[]",
            "not json"
        )) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                fetcher.toRegisteredClient(clientId, "id", bad.getBytes(StandardCharsets.UTF_8))
            )
                .as(bad)
                .isInstanceOf(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> fetcher.fetch("https://127.0.0.1/client.json", "id")).isInstanceOf(
            ClientMetadataDocumentFetcher.InvalidClientMetadataException.class
        );
    }

    @Test
    void signingKeyFromPem() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String pem =
            "-----BEGIN PRIVATE KEY-----\n" +
            Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(
                generator.generateKeyPair().getPrivate().getEncoded()
            ) +
            "\n-----END PRIVATE KEY-----\n";
        com.nimbusds.jose.jwk.RSAKey key = McpSigningKeys.fromPem(pem);
        assertThat(key.isPrivate()).isTrue();
        assertThat(key.getKeyID()).isNotBlank();
        assertThat(McpSigningKeys.fromPem(pem).getKeyID()).isEqualTo(key.getKeyID());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> McpSigningKeys.fromPem("garbage")).isInstanceOf(
            IllegalArgumentException.class
        );
    }
}
