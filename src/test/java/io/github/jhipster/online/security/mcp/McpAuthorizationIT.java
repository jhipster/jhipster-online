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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.sun.net.httpserver.HttpServer;
import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.service.McpAuthorizationService;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The OAuth 2.1 authorization server and the {@code /mcp} resource server, end to end: registration, login, consent,
 * PKCE, tokens, refresh rotation, scopes and revocation.
 */
@AutoConfigureMockMvc
@IntegrationTest
class McpAuthorizationIT {

    private static final String ISSUER = "http://localhost";

    private static final String RESOURCE = "http://localhost/mcp";

    private static final String REDIRECT_URI = "http://127.0.0.1:9999/callback";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private McpAuthorizationService mcpAuthorizationService;

    @Autowired
    private io.github.jhipster.online.service.UserService userService;

    @Autowired
    private io.github.jhipster.online.repository.UserRepository userRepository;

    @Autowired
    private JWKSource<SecurityContext> mcpJwkSource;

    @Autowired
    private RSAKey mcpSigningKey;

    @AfterEach
    void revokeEverything() {
        mcpAuthorizationService.revokeAll("user");
    }

    @Test
    void authorizationServerMetadata() throws Exception {
        mockMvc
            .perform(get("/.well-known/oauth-authorization-server"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.issuer").value(ISSUER))
            .andExpect(jsonPath("$.authorization_endpoint").value(ISSUER + "/oauth2/authorize"))
            .andExpect(jsonPath("$.token_endpoint").value(ISSUER + "/oauth2/token"))
            .andExpect(jsonPath("$.registration_endpoint").value(ISSUER + "/oauth2/register"))
            .andExpect(jsonPath("$.code_challenge_methods_supported[0]").value("S256"))
            .andExpect(jsonPath("$.code_challenge_methods_supported.length()").value(1))
            .andExpect(jsonPath("$.scopes_supported.length()").value(McpScopes.ALL.size()))
            .andExpect(jsonPath("$.grant_types_supported.length()").value(2))
            .andExpect(jsonPath("$.authorization_response_iss_parameter_supported").value(true))
            .andExpect(jsonPath("$.client_id_metadata_document_supported").value(true));
    }

    @Test
    void protectedResourceMetadata() throws Exception {
        mockMvc
            .perform(get("/.well-known/oauth-protected-resource/mcp"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resource").value(RESOURCE))
            .andExpect(jsonPath("$.authorization_servers[0]").value(ISSUER))
            .andExpect(jsonPath("$.scopes_supported.length()").value(McpScopes.ALL.size()))
            .andExpect(jsonPath("$.tls_client_certificate_bound_access_tokens").value(false));
    }

    @Test
    void mcpWithoutTokenAnswers401WithResourceMetadata() throws Exception {
        MvcResult result = mockMvc.perform(get("/mcp/test")).andExpect(status().isUnauthorized()).andReturn();
        assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
            .startsWith("Bearer")
            .contains("resource_metadata=\"http://localhost/.well-known/oauth-protected-resource/mcp\"");
    }

    @Test
    void registrationRefusesUnsafeMetadata() throws Exception {
        mockMvc
            .perform(
                post("/oauth2/register").contentType(MediaType.APPLICATION_JSON).content(registration("http://example.com/callback", null))
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_redirect_uri"));
        mockMvc
            .perform(
                post("/oauth2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(registration("https://github.com@evil.example/callback", null))
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_redirect_uri"));
        mockMvc
            .perform(
                post("/oauth2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"client_name\":\"x\",\"redirect_uris\":[\"" + REDIRECT_URI + "\"],\"grant_types\":[\"client_credentials\"]}"
                    )
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_client_metadata"));
        mockMvc
            .perform(post("/oauth2/register").contentType(MediaType.APPLICATION_JSON).content("{\"client_name\":\"x\"}"))
            .andExpect(status().isBadRequest());
    }

    @Autowired
    private org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository registeredClientRepository;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void registrationKeepsOnlyMcpScopes() throws Exception {
        JsonNode client = register("jdl:read openid admin");
        assertThat(client.get("scope").asString()).isEqualTo("jdl:read");
        assertThat(client.get("token_endpoint_auth_method").asString()).isEqualTo("none");
        JsonNode all = register(null);
        assertThat(all.get("scope").asString().split(" ")).containsExactlyInAnyOrderElementsOf(McpScopes.ALL);
    }

    @Test
    void fullFlowWithRefreshRotationAndRevocation() throws Exception {
        String clientId = register("jdl:read jdl:write").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");

        JsonNode claims = decodeClaims(tokens.accessToken());
        JsonNode audience = claims.get("aud");
        assertThat(audience.isArray() ? audience.get(0).asString() : audience.asString()).isEqualTo(RESOURCE);
        assertThat(claims.get("iss").asString()).isEqualTo(ISSUER);
        assertThat(claims.get("sub").asString()).isEqualTo("user");
        assertThat(claims.has(ActiveAuthorizationValidator.AUTHORIZATION_ID_CLAIM)).isTrue();

        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.login").value("user"))
            .andExpect(jsonPath("$.scopes[0]").value("jdl:read"));

        // A scope the token lacks: 403, and the challenge lists what the token has plus what is missing.
        MvcResult forbidden = mockMvc
            .perform(get("/mcp/test/write").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isForbidden())
            .andReturn();
        assertThat(forbidden.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
            .contains("error=\"insufficient_scope\"")
            .contains("scope=\"jdl:read jdl:write\"")
            .contains("resource_metadata=");

        // The MCP token is not a website token.
        mockMvc
            .perform(get("/api/account").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isUnauthorized());

        // Refresh rotation: a new refresh token, and the old one no longer works.
        MvcResult refreshed = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isOk())
            .andReturn();
        JsonNode refreshedTokens = JSON.readTree(refreshed.getResponse().getContentAsString());
        String newRefreshToken = refreshedTokens.get("refresh_token").asString();
        assertThat(newRefreshToken).isNotEqualTo(tokens.refreshToken());
        // (Using the old refresh token again revokes the grant: see replayedRefreshTokenRevokesTheWholeGrant.)

        // The account page lists the client, and revoking it kills its tokens.
        String websiteToken = websiteToken();
        MvcResult list = mockMvc
            .perform(get("/api/account/mcp-authorizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].clientId").value(clientId))
            .andExpect(jsonPath("$[0].scopes[0]").value("jdl:read"))
            .andReturn();
        String registeredClientId = JSON.readTree(list.getResponse().getContentAsString()).get(0).get("id").asString();
        mockMvc
            .perform(
                delete("/api/account/mcp-authorizations/" + registeredClientId).header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken)
            )
            .andExpect(status().isNoContent());
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshedTokens.get("access_token").asString()))
            .andExpect(status().isUnauthorized());
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", newRefreshToken)
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest());
    }

    @Test
    void replayedRefreshTokenRevokesTheWholeGrant() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        MvcResult refreshed = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isOk())
            .andReturn();
        JsonNode current = JSON.readTree(refreshed.getResponse().getContentAsString());
        String currentAccessToken = current.get("access_token").asString();
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + currentAccessToken)).andExpect(status().isOk());

        // Someone uses the rotated refresh token again: refused, and the grant it belonged to is revoked.
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", current.get("refresh_token").asString())
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
        // The access token of that grant stops working at once.
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + currentAccessToken))
            .andExpect(status().isUnauthorized());
        // And the client leaves the AI assistants page.
        mockMvc
            .perform(get("/api/account/mcp-authorizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.clientId == '" + clientId + "')]").isEmpty());
    }

    @Test
    void twoRefreshesWithTheSameTokenAtOnceRevokeTheGrant() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        CyclicBarrier barrier = new CyclicBarrier(2);
        Callable<MvcResult> refresh = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return mockMvc
                .perform(
                    post("/oauth2/token")
                        .param("grant_type", "refresh_token")
                        .param("refresh_token", tokens.refreshToken())
                        .param("client_id", clientId)
                )
                .andReturn();
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<MvcResult> results;
        try {
            // Bounded: a refresh that stalls fails the test instead of holding it
            List<Future<MvcResult>> futures = executor.invokeAll(List.of(refresh, refresh), 30, TimeUnit.SECONDS);
            results = List.of(futures.get(0).get(), futures.get(1).get());
        } finally {
            executor.shutdownNow();
        }

        // Only one of the two gets tokens, and the other is a detected replay: it revokes the grant.
        List<MvcResult> succeeded = results
            .stream()
            .filter(result -> result.getResponse().getStatus() == 200)
            .toList();
        assertThat(succeeded).hasSize(1);
        MvcResult refused = results
            .stream()
            .filter(result -> result.getResponse().getStatus() != 200)
            .findFirst()
            .orElseThrow();
        assertThat(refused.getResponse().getStatus()).isEqualTo(400);
        assertThat(refused.getResponse().getContentAsString()).contains("invalid_grant");
        JsonNode winner = JSON.readTree(succeeded.get(0).getResponse().getContentAsString());
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", winner.get("refresh_token").asString())
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + winner.get("access_token").asString()))
            .andExpect(status().isUnauthorized());
    }

    @Autowired
    private org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService authorizationService;

    @Autowired
    private org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService authorizationConsentService;

    private static final org.springframework.security.oauth2.server.authorization.OAuth2TokenType CODE =
        new org.springframework.security.oauth2.server.authorization.OAuth2TokenType("code");

    /** What a code exchange saves: a new access token, and the code marked used. */
    private static org.springframework.security.oauth2.server.authorization.OAuth2Authorization exchanged(
        org.springframework.security.oauth2.server.authorization.OAuth2Authorization read,
        String accessToken
    ) {
        Instant now = Instant.now();
        return org.springframework.security.oauth2.server.authorization.OAuth2Authorization.from(read)
            .accessToken(
                new org.springframework.security.oauth2.core.OAuth2AccessToken(
                    org.springframework.security.oauth2.core.OAuth2AccessToken.TokenType.BEARER,
                    accessToken,
                    now,
                    now.plusSeconds(300)
                )
            )
            .token(
                read.getToken(org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode.class).getToken(),
                metadata ->
                    metadata.put(
                        org.springframework.security.oauth2.server.authorization.OAuth2Authorization.Token.INVALIDATED_METADATA_NAME,
                        true
                    )
            )
            .build();
    }

    /** What a refresh saves: a new access token and a new refresh token. */
    private static org.springframework.security.oauth2.server.authorization.OAuth2Authorization rotated(
        org.springframework.security.oauth2.server.authorization.OAuth2Authorization read,
        String suffix
    ) {
        Instant now = Instant.now();
        return org.springframework.security.oauth2.server.authorization.OAuth2Authorization.from(read)
            .accessToken(
                new org.springframework.security.oauth2.core.OAuth2AccessToken(
                    org.springframework.security.oauth2.core.OAuth2AccessToken.TokenType.BEARER,
                    "access-" + suffix,
                    now,
                    now.plusSeconds(300)
                )
            )
            .refreshToken(new org.springframework.security.oauth2.core.OAuth2RefreshToken("refresh-" + suffix, now, now.plusSeconds(3600)))
            .build();
    }

    @Test
    void anAuthorizationCodeGivesTokensOnceEvenToTwoExchangesAtOnce() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        String code = authorizationCode(clientId, "jdl:read", Pkce.create(), login());
        // Two exchanges on their own threads both read the unused code, then save at the same moment
        CyclicBarrier bothRead = new CyclicBarrier(2);
        Callable<String> exchange = () -> {
            String accessToken = "access-" + Thread.currentThread().getName();
            var read = authorizationService.findByToken(code, CODE);
            bothRead.await(10, TimeUnit.SECONDS);
            try {
                authorizationService.save(exchanged(read, accessToken));
                return accessToken;
            } catch (org.springframework.security.oauth2.core.OAuth2AuthenticationException e) {
                return null;
            }
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<String> issued = new java.util.ArrayList<>();
        try {
            for (Future<String> future : executor.invokeAll(List.of(exchange, exchange), 30, TimeUnit.SECONDS)) {
                issued.add(future.get());
            }
        } finally {
            executor.shutdownNow();
        }

        // Only one save gets tokens, and the stored grant holds its token
        List<String> winners = issued.stream().filter(java.util.Objects::nonNull).toList();
        assertThat(winners).hasSize(1);
        var stored = authorizationService.findByToken(winners.get(0), null);
        assertThat(stored).isNotNull();
        assertThat(stored.getAccessToken().getToken().getTokenValue()).isEqualTo(winners.get(0));
    }

    @Test
    void aCodeExchangeAfterARevocationDoesNotBringTheGrantBack() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        String code = authorizationCode(clientId, "jdl:read", Pkce.create(), login());
        var read = authorizationService.findByToken(code, CODE);

        mcpAuthorizationService.revokeAll("user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authorizationService.save(exchanged(read, "access-late"))).isInstanceOf(
            org.springframework.security.oauth2.core.OAuth2AuthenticationException.class
        );
        assertThat(authorizationService.findById(read.getId())).isNull();
    }

    @Test
    void twoRefreshesThatBothReadTheTokenRevokeTheGrant() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        // Each refresh runs on its own thread, as the guard remembers the presented token per thread: both read the
        // active token before either saves
        java.util.concurrent.CountDownLatch bothRead = new java.util.concurrent.CountDownLatch(2);
        Callable<Boolean> refresh = () -> {
            var read = authorizationService.findByToken(
                tokens.refreshToken(),
                org.springframework.security.oauth2.server.authorization.OAuth2TokenType.REFRESH_TOKEN
            );
            bothRead.countDown();
            assertThat(bothRead.await(10, TimeUnit.SECONDS)).isTrue();
            try {
                authorizationService.save(rotated(read, Thread.currentThread().getName()));
                return true;
            } catch (org.springframework.security.oauth2.core.OAuth2AuthenticationException e) {
                return false;
            }
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Boolean> saved;
        try {
            List<Future<Boolean>> futures = executor.invokeAll(List.of(refresh, refresh), 30, TimeUnit.SECONDS);
            saved = List.of(futures.get(0).get(), futures.get(1).get());
        } finally {
            executor.shutdownNow();
        }

        assertThat(saved).containsExactlyInAnyOrder(true, false);
        // The loser is a replay: the grant is revoked, the winner's tokens included
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isUnauthorized());
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from oauth2_authorization a join oauth2_registered_client c on c.id = a.registered_client_id where c.client_id = ?",
                Integer.class,
                clientId
            )
        ).isZero();
    }

    @Test
    void aRefreshThatReadTheTokenBeforeItsRevocationIsRefused() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        var read = authorizationService.findByToken(
            tokens.refreshToken(),
            org.springframework.security.oauth2.server.authorization.OAuth2TokenType.REFRESH_TOKEN
        );

        // The client revokes the refresh token while the refresh is running (another thread, as another request)
        Executors.newSingleThreadExecutor()
            .submit(() -> {
                mockMvc
                    .perform(post("/oauth2/revoke").param("token", tokens.refreshToken()).param("client_id", clientId))
                    .andExpect(status().isOk());
                return null;
            })
            .get(30, TimeUnit.SECONDS);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authorizationService.save(rotated(read, "late"))).isInstanceOf(
            org.springframework.security.oauth2.core.OAuth2AuthenticationException.class
        );
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", "refresh-late")
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest());
    }

    @Test
    void aRevokedAccessTokenStaysRevokedAfterARefresh() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());

        mockMvc
            .perform(
                post("/oauth2/revoke")
                    .param("token", tokens.accessToken())
                    .param("token_type_hint", "access_token")
                    .param("client_id", clientId)
            )
            .andExpect(status().isOk());

        // Revoking the access token ends the grant: the refresh token cannot bring a token back
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isUnauthorized());
    }

    /** Each variant on a fresh grant: a request that follows another one would find the grant already ended. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = { true, false })
    void revokingAnAccessTokenThatARefreshReplacedEndsTheGrant(boolean withTypeHint) throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        String otherClientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        MvcResult refreshed = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isOk())
            .andReturn();
        JsonNode refreshedTokens = JSON.readTree(refreshed.getResponse().getContentAsString());
        String newAccessToken = refreshedTokens.get("access_token").asString();
        // The replaced token still passes validation until it expires
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());

        // Another client cannot revoke it
        mockMvc
            .perform(post("/oauth2/revoke").param("token", tokens.accessToken()).param("client_id", otherClientId))
            .andExpect(status().is4xxClientError());
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + newAccessToken)).andExpect(status().isOk());

        // Its own client can, with or without a type hint, and the whole grant ends
        var revocation = post("/oauth2/revoke").param("token", tokens.accessToken()).param("client_id", clientId);
        if (withTypeHint) {
            revocation.param("token_type_hint", "access_token");
        }
        mockMvc.perform(revocation).andExpect(status().isOk());
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isUnauthorized());
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + newAccessToken))
            .andExpect(status().isUnauthorized());
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", refreshedTokens.get("refresh_token").asString())
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest());
        // Revoking it again changes nothing, and is still a success
        mockMvc
            .perform(post("/oauth2/revoke").param("token", tokens.accessToken()).param("client_id", clientId))
            .andExpect(status().isOk());
    }

    @Test
    void signingOutOfTheWebsiteEndsTheSignInPageSessionAndKeepsTheGrants() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        MockHttpSession session = login();

        // Without the CSRF token, another site cannot sign the user out
        mockMvc.perform(post("/login/sign-out").session(session)).andExpect(status().isForbidden());
        assertThat(session.isInvalid()).isFalse();

        mockMvc.perform(post("/login/sign-out").session(session).with(csrf())).andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());
    }

    @Test
    void aPasswordChangeEndsTheSignInSessionsOpenedBefore() throws Throwable {
        String clientId = register("jdl:read").get("client_id").asString();
        MockHttpSession session = login();
        consentState(clientId, "jdl:read", Pkce.create(), session);

        withAnotherPasswordHash(() -> {
            // The consent page sends the session back to sign in, with the new password
            mockMvc
                .perform(
                    get("/oauth2/consent").session(session).param("client_id", clientId).param("scope", "jdl:read").param("state", "s")
                )
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string(HttpHeaders.LOCATION, org.hamcrest.Matchers.endsWith("/login")));
            assertThat(session.isInvalid()).isTrue();
        });
    }

    @Test
    void aSignInSessionOpenedBeforeAPasswordChangeCannotApproveAnAssistant() throws Throwable {
        String clientId = register("jdl:read").get("client_id").asString();
        MockHttpSession session = login();
        String state = consentState(clientId, "jdl:read", Pkce.create(), session);

        withAnotherPasswordHash(() -> {
            // The approval goes to the authorization endpoint: it is refused there too, and no code is issued
            MvcResult approval = mockMvc
                .perform(
                    post("/oauth2/authorize").session(session).param("client_id", clientId).param("state", state).param("scope", "jdl:read")
                )
                .andReturn();
            String location = approval.getResponse().getRedirectedUrl();
            assertThat(location == null || !location.contains("code=")).isTrue();
            assertThat(session.isInvalid()).isTrue();
            assertThat(
                jdbcTemplate.queryForObject(
                    "select count(*) from oauth2_authorization where principal_name = ? and authorization_code_value is not null",
                    Integer.class,
                    "user"
                )
            ).isZero();
        });
    }

    @Test
    void aSignInSessionKeepsWorkingWhileThePasswordStaysTheSame() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        MockHttpSession session = login();
        consentState(clientId, "jdl:read", Pkce.create(), session);
        // Another sign-in of the same account changes nothing
        login();

        consentState(clientId, "jdl:read", Pkce.create(), session);
        assertThat(session.isInvalid()).isFalse();
    }

    /** Runs the checks while the user's stored password hash is another one, as after a change or a reset. */
    private void withAnotherPasswordHash(org.junit.jupiter.api.function.Executable checks) throws Throwable {
        var transactions = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        String previous = jdbcTemplate.queryForObject("select password_hash from jhi_user where login = ?", String.class, "user");
        transactions.executeWithoutResult(status ->
            jdbcTemplate.update("update jhi_user set password_hash = ? where login = ?", "$2a$10$" + "x".repeat(53), "user")
        );
        try {
            checks.execute();
        } finally {
            transactions.executeWithoutResult(status ->
                jdbcTemplate.update("update jhi_user set password_hash = ? where login = ?", previous, "user")
            );
        }
    }

    @Test
    void aConsentApprovalThatReadItsAuthorizationBeforeARevocationDoesNotBringTheGrantBack() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        String state = consentState(clientId, "jdl:read", Pkce.create(), login());
        // The approval reads the pending authorization, then the user revokes everything before it saves
        var read = authorizationService.findByToken(
            state,
            new org.springframework.security.oauth2.server.authorization.OAuth2TokenType("state")
        );
        assertThat(read).isNotNull();
        mcpAuthorizationService.revokeAll("user");

        // The approval saves the consent first, then the authorization with its new code: neither is stored, so no
        // other authorization request can skip the consent page in between
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            authorizationConsentService.save(
                org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent.withId(
                    read.getRegisteredClientId(),
                    read.getPrincipalName()
                )
                    .scope("jdl:read")
                    .build()
            )
        ).isInstanceOf(org.springframework.security.oauth2.core.OAuth2AuthenticationException.class);
        Instant now = Instant.now();
        var approved = org.springframework.security.oauth2.server.authorization.OAuth2Authorization.from(read)
            .token(
                new org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode("code-late", now, now.plusSeconds(300))
            )
            .build();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authorizationService.save(approved)).isInstanceOf(
            org.springframework.security.oauth2.core.OAuth2AuthenticationException.class
        );

        assertThat(authorizationService.findById(read.getId())).isNull();
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from oauth2_authorization_consent where registered_client_id = ?",
                Integer.class,
                read.getRegisteredClientId()
            )
        ).isZero();
    }

    @Test
    void anAuthorizationRequestThatReadTheConsentBeforeARevocationGetsNoCode() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        var granted = authorizationService.findByToken(authorizationCode(clientId, "jdl:read", Pkce.create(), login()), CODE);
        // A second authorization request finds the consent and skips the consent page, then the user revokes
        // everything before it saves its authorization
        var reused = grantedFromStoredConsent(granted, "code-reused");
        mcpAuthorizationService.revokeAll("user");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authorizationService.save(reused)).isInstanceOf(
            org.springframework.security.oauth2.core.OAuth2AuthenticationException.class
        );
        assertThat(authorizationService.findById(reused.getId())).isNull();
    }

    @Test
    void anAuthorizationRequestThatReusesTheConsentDuringARevocationLeavesNoGrant() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int attempt = 0; attempt < 10; attempt++) {
                var granted = authorizationService.findByToken(authorizationCode(clientId, "jdl:read", Pkce.create(), login()), CODE);
                var reused = grantedFromStoredConsent(granted, "code-reused-" + attempt);
                // The save of the authorization and the revocation start at the same moment, on threads of their own
                CyclicBarrier bothReady = new CyclicBarrier(2);
                Callable<Void> grant = () -> {
                    bothReady.await(10, TimeUnit.SECONDS);
                    try {
                        authorizationService.save(reused);
                    } catch (org.springframework.security.oauth2.core.OAuth2AuthenticationException refused) {
                        // The revocation committed first
                    }
                    return null;
                };
                Callable<Void> revocation = () -> {
                    bothReady.await(10, TimeUnit.SECONDS);
                    mcpAuthorizationService.revokeAll("user");
                    return null;
                };
                for (Future<Void> future : executor.invokeAll(List.of(grant, revocation), 30, TimeUnit.SECONDS)) {
                    future.get();
                }

                // Whichever came first, the revocation leaves no authorization and no consent behind
                assertThat(
                    jdbcTemplate.queryForObject("select count(*) from oauth2_authorization where principal_name = ?", Integer.class, "user")
                ).isZero();
                assertThat(
                    jdbcTemplate.queryForObject(
                        "select count(*) from oauth2_authorization_consent where principal_name = ?",
                        Integer.class,
                        "user"
                    )
                ).isZero();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void anAuthorizationRequestReusingTheConsentWaitsForTheGrantLockOfTheUser() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        var granted = authorizationService.findByToken(authorizationCode(clientId, "jdl:read", Pkce.create(), login()), CODE);
        var reused = grantedFromStoredConsent(granted, "code-reused");

        // A transaction at read committed holds the lock a revocation takes first: the request waits for it to end,
        // before it inserts anything
        Future<Boolean> save = whileHolding(
            status -> assertThat(McpGrantLock.lock(jdbcTemplate, "user")).isTrue(),
            () -> authorizationService.save(reused)
        );

        assertThat(save.get(30, TimeUnit.SECONDS)).isTrue();
        assertThat(authorizationService.findById(reused.getId())).isNotNull();
    }

    @Test
    void aRevocationInsideAReadCommittedTransactionStillCatchesAGrantReusingTheConsent() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        var granted = authorizationService.findByToken(authorizationCode(clientId, "jdl:read", Pkce.create(), login()), CODE);
        var reused = grantedFromStoredConsent(granted, "code-reused");

        // As when the account service revokes the grants in its own transaction, at read committed
        Future<Boolean> save = whileHolding(status -> mcpAuthorizationService.revokeAll("user"), () -> authorizationService.save(reused));

        assertThat(save.get(30, TimeUnit.SECONDS)).isFalse();
        assertThat(
            jdbcTemplate.queryForObject("select count(*) from oauth2_authorization where principal_name = ?", Integer.class, "user")
        ).isZero();
    }

    @Test
    void changingTheLoginInAReadCommittedTransactionCatchesAGrantReusingTheConsentThatWaitsForIt() throws Exception {
        String login = "mcp-grant-lock-it";
        io.github.jhipster.online.domain.User account = new io.github.jhipster.online.domain.User();
        account.setLogin(login);
        account.setPassword("x".repeat(60));
        account.setActivated(true);
        account.setEmail(login + "@localhost");
        account.setLangKey("en");
        account = userRepository.saveAndFlush(account);
        try {
            String clientId = register("jdl:read").get("client_id").asString();
            var granted = authorizationService.findByToken(authorizationCode(clientId, "jdl:read", Pkce.create(), login()), CODE);
            // A grant and a consent of this account, and the save a second authorization request would make
            // The pool does not auto-commit: a write outside a transaction would be rolled back
            new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status ->
                jdbcTemplate.update(
                    "insert into oauth2_authorization_consent (registered_client_id, principal_name, authorities) values (?, ?, ?)",
                    granted.getRegisteredClientId(),
                    login,
                    "SCOPE_jdl:read"
                )
            );
            authorizationService.save(
                org.springframework.security.oauth2.server.authorization.OAuth2Authorization.from(
                    grantedFromStoredConsent(granted, "code-first")
                )
                    .principalName(login)
                    .build()
            );
            var reused = org.springframework.security.oauth2.server.authorization.OAuth2Authorization.from(
                grantedFromStoredConsent(granted, "code-reused")
            )
                .principalName(login)
                .build();
            io.github.jhipster.online.service.dto.UserDTO renamed = new io.github.jhipster.online.service.dto.UserDTO(account);
            renamed.setLogin(login + "-renamed");

            // The account service renames the user, which revokes the grants of the old login, in a transaction at
            // read committed that stays open until the save is seen waiting for a lock
            var accountTransaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
            accountTransaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
            java.util.concurrent.CountDownLatch revoked = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<?> rename = executor.submit(() ->
                    accountTransaction.executeWithoutResult(status -> {
                        assertThat(userService.updateUser(renamed)).isPresent();
                        revoked.countDown();
                        try {
                            release.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    })
                );
                assertThat(revoked.await(30, TimeUnit.SECONDS)).isTrue();
                java.util.concurrent.atomic.AtomicReference<Thread> saver = new java.util.concurrent.atomic.AtomicReference<>();
                Future<Boolean> save = executor.submit(() -> {
                    saver.set(Thread.currentThread());
                    try {
                        authorizationService.save(reused);
                        return true;
                    } catch (org.springframework.security.oauth2.core.OAuth2AuthenticationException refused) {
                        return false;
                    }
                });
                // The save reaches the user's grant lock, and stays there, before the account transaction commits
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                while (!waitsForTheGrantLock(saver.get())) {
                    assertThat(save.isDone()).isFalse();
                    assertThat(System.nanoTime()).isLessThan(deadline);
                    Thread.sleep(10);
                }
                Thread.sleep(500);
                assertThat(waitsForTheGrantLock(saver.get())).isTrue();
                assertThat(save.isDone()).isFalse();
                release.countDown();
                rename.get(30, TimeUnit.SECONDS);

                assertThat(save.get(30, TimeUnit.SECONDS)).isFalse();
                assertThat(
                    jdbcTemplate.queryForObject("select count(*) from oauth2_authorization where principal_name = ?", Integer.class, login)
                ).isZero();
            } finally {
                release.countDown();
                executor.shutdown();
            }
        } finally {
            Long accountId = account.getId();
            new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbcTemplate.update("delete from oauth2_authorization where principal_name like ?", login + "%");
                jdbcTemplate.update("delete from oauth2_authorization_consent where principal_name like ?", login + "%");
                jdbcTemplate.update("delete from jhi_user_authority where user_id = ?", accountId);
                jdbcTemplate.update("delete from jhi_user where id = ?", accountId);
            });
        }
    }

    /** Whether the thread is running the locking query of {@link McpGrantLock#lock}. */
    private static boolean waitsForTheGrantLock(Thread thread) {
        return (
            thread != null &&
            java.util.Arrays.stream(thread.getStackTrace()).anyMatch(
                frame -> frame.getClassName().equals(McpGrantLock.class.getName()) && frame.getMethodName().equals("lock")
            )
        );
    }

    /**
     * Runs the work in a transaction at read committed on a thread of its own, starts the save on another thread
     * while that transaction is open, checks that the save is waiting at the user's grant lock, then commits it.
     *
     * @return whether the save succeeded
     */
    private Future<Boolean> whileHolding(java.util.function.Consumer<org.springframework.transaction.TransactionStatus> work, Runnable save)
        throws Exception {
        var holder = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        holder.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> holding = executor.submit(() ->
                holder.executeWithoutResult(status -> {
                    work.accept(status);
                    held.countDown();
                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                })
            );
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            java.util.concurrent.atomic.AtomicReference<Thread> saver = new java.util.concurrent.atomic.AtomicReference<>();
            Future<Boolean> saving = executor.submit(() -> {
                saver.set(Thread.currentThread());
                try {
                    save.run();
                    return true;
                } catch (org.springframework.security.oauth2.core.OAuth2AuthenticationException refused) {
                    return false;
                }
            });
            // The save reaches the user's grant lock, and stays there, while the transaction is open
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!waitsForTheGrantLock(saver.get())) {
                assertThat(saving.isDone()).isFalse();
                assertThat(System.nanoTime()).isLessThan(deadline);
                Thread.sleep(10);
            }
            Thread.sleep(500);
            assertThat(waitsForTheGrantLock(saver.get())).isTrue();
            release.countDown();
            holding.get(30, TimeUnit.SECONDS);
            saving.get(30, TimeUnit.SECONDS);
            return saving;
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }

    @Test
    void anAuthorizationGrantedFromAStoredConsentIsSaved() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        var granted = authorizationService.findByToken(authorizationCode(clientId, "jdl:read", Pkce.create(), login()), CODE);
        var reused = grantedFromStoredConsent(granted, "code-reused");

        authorizationService.save(reused);

        assertThat(authorizationService.findById(reused.getId())).isNotNull();
    }

    /** The authorization a second authorization request saves when the consent already covers its scopes. */
    private static org.springframework.security.oauth2.server.authorization.OAuth2Authorization grantedFromStoredConsent(
        org.springframework.security.oauth2.server.authorization.OAuth2Authorization granted,
        String code
    ) {
        Instant now = Instant.now();
        return org.springframework.security.oauth2.server.authorization.OAuth2Authorization.from(granted)
            .id(java.util.UUID.randomUUID().toString())
            .token(new org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode(code, now, now.plusSeconds(300)))
            .build();
    }

    @Test
    void aRetiredRefreshTokenPresentedByAnotherClientRevokesNothing() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        String otherClientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        MvcResult refreshed = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isOk())
            .andReturn();
        String currentAccessToken = JSON.readTree(refreshed.getResponse().getContentAsString()).get("access_token").asString();

        // The retired token, presented at the revocation endpoint by another client, is not found: nothing is revoked
        mockMvc.perform(post("/oauth2/revoke").param("token", tokens.refreshToken()).param("client_id", otherClientId));

        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + currentAccessToken)).andExpect(status().isOk());
    }

    @Test
    void publicClientsCannotIntrospectWithARefreshGrantType() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        mockMvc
            .perform(
                post("/oauth2/introspect")
                    .param("token", tokens.refreshToken())
                    .param("grant_type", "refresh_token")
                    .param("client_id", clientId)
            )
            .andExpect(status().isUnauthorized());
    }

    @Test
    void clientIdsAreCaseSensitive() {
        assertThat(
            jdbcTemplate.queryForObject(
                "select collation_name from information_schema.columns where table_name = 'oauth2_registered_client' and column_name = 'client_id'",
                String.class
            )
        ).isEqualTo("utf8mb4_bin");
    }

    @Test
    void publicClientRevokesItsOwnRefreshToken() throws Exception {
        mockMvc
            .perform(get("/.well-known/oauth-authorization-server"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.revocation_endpoint_auth_methods_supported").value(org.hamcrest.Matchers.hasItem("none")));
        String clientId = register("jdl:read").get("client_id").asString();
        String otherClientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());

        // Another client cannot revoke it (RFC 7009 2.1: the request is refused), and the token stays valid.
        mockMvc
            .perform(post("/oauth2/revoke").param("token", tokens.refreshToken()).param("client_id", otherClientId))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_client"));
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());
        // An unknown client is refused.
        mockMvc
            .perform(post("/oauth2/revoke").param("token", tokens.refreshToken()).param("client_id", "nobody"))
            .andExpect(status().isUnauthorized());
        // Introspection stays closed to public clients.
        mockMvc
            .perform(post("/oauth2/introspect").param("token", tokens.accessToken()).param("client_id", clientId))
            .andExpect(status().isUnauthorized());

        mockMvc
            .perform(post("/oauth2/revoke").param("token", tokens.refreshToken()).param("client_id", clientId))
            .andExpect(status().isOk());
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isUnauthorized());
        // The assistant leaves the AI assistants page.
        String websiteToken = websiteToken();
        mockMvc
            .perform(get("/api/account/mcp-authorizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.clientId == '" + clientId + "')]").isEmpty());
        // One holding a sign-in code is listed (and can be revoked) until the code expires unused.
        authorizationCode(otherClientId, "jdl:read", Pkce.create(), login());
        mockMvc
            .perform(get("/api/account/mcp-authorizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken))
            .andExpect(jsonPath("$[?(@.clientId == '" + otherClientId + "')]").isNotEmpty());
        String otherId = registeredClientRepository.findByClientId(otherClientId).getId();
        // (Connections do not auto-commit here: write in a transaction.)
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update(
                "update oauth2_authorization set authorization_code_expires_at = ? where registered_client_id = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60)),
                otherId
            )
        );
        mockMvc
            .perform(get("/api/account/mcp-authorizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken))
            .andExpect(jsonPath("$[?(@.clientId == '" + otherClientId + "')]").isEmpty());
    }

    @Test
    void consentEndsWithTheLastTokenThatWorks() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        String liveClientId = register("jdl:read").get("client_id").asString();
        authorize(clientId, "jdl:read");
        authorize(liveClientId, "jdl:read");
        String registeredClientId = registeredClientRepository.findByClientId(clientId).getId();
        String liveRegisteredClientId = registeredClientRepository.findByClientId(liveClientId).getId();

        // Every token of the first client expires: the account page no longer lists it
        java.sql.Timestamp past = java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(60));
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update(
                "update oauth2_authorization set access_token_expires_at = ?, refresh_token_expires_at = ?, " +
                    "authorization_code_expires_at = ? where registered_client_id = ?",
                past,
                past,
                past,
                registeredClientId
            )
        );
        mockMvc
            .perform(get("/api/account/mcp-authorizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken()))
            .andExpect(jsonPath("$[?(@.clientId == '" + clientId + "')]").isEmpty())
            .andExpect(jsonPath("$[?(@.clientId == '" + liveClientId + "')]").isNotEmpty());

        // Before the cleanup runs, its consent, which the user can no longer revoke from the page, is not reused either
        MvcResult beforeCleanup = mockMvc
            .perform(authorizeRequest(clientId, "jdl:read", Pkce.create()).session(login()))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        assertThat(UriComponentsBuilder.fromUriString(beforeCleanup.getResponse().getRedirectedUrl()).build().getPath()).isEqualTo(
            "/oauth2/consent"
        );

        // The cleanup removes its consent too, and keeps the consent of the client that still has tokens
        mcpAuthorizationService.removeExpired();
        String consents = "select count(*) from oauth2_authorization_consent where registered_client_id = ?";
        assertThat(jdbcTemplate.queryForObject(consents, Integer.class, registeredClientId)).isZero();
        assertThat(jdbcTemplate.queryForObject(consents, Integer.class, liveRegisteredClientId)).isEqualTo(1);

        // So the next authorization asks the user again instead of handing out new tokens silently
        MvcResult result = mockMvc
            .perform(authorizeRequest(clientId, "jdl:read", Pkce.create()).session(login()))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        assertThat(UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build().getPath()).isEqualTo(
            "/oauth2/consent"
        );
    }

    @Test
    void anAuthorizationIsKeptWhileAReplacedAccessTokenWorks() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isOk());
        String registeredClientId = registeredClientRepository.findByClientId(clientId).getId();
        // Every current credential expired two days ago, but the access token the refresh replaced lives on
        java.sql.Timestamp twoDaysAgo = java.sql.Timestamp.from(Instant.now().minus(2, java.time.temporal.ChronoUnit.DAYS));
        java.sql.Timestamp later = java.sql.Timestamp.from(Instant.now().plusSeconds(3600));
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.update(
                "update oauth2_authorization set refresh_token_expires_at = ?, access_token_expires_at = ?, " +
                    "authorization_code_expires_at = ? where registered_client_id = ?",
                twoDaysAgo,
                twoDaysAgo,
                twoDaysAgo,
                registeredClientId
            );
            jdbcTemplate.update(
                "update mcp_retired_access_token set expires_at = ? where authorization_id in " +
                    "(select id from oauth2_authorization where registered_client_id = ?)",
                later,
                registeredClientId
            );
        });

        mcpAuthorizationService.removeExpired();

        String rows = "select count(*) from oauth2_authorization where registered_client_id = ?";
        assertThat(jdbcTemplate.queryForObject(rows, Integer.class, registeredClientId)).isEqualTo(1);
    }

    @Test
    void anAuthorizationIsKeptWhileItsLongestLivedTokenWorks() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        String registeredClientId = registeredClientRepository.findByClientId(clientId).getId();
        // The refresh token expired two days ago, but the access token lives on (lifetimes are configured apart)
        java.sql.Timestamp twoDaysAgo = java.sql.Timestamp.from(Instant.now().minus(2, java.time.temporal.ChronoUnit.DAYS));
        java.sql.Timestamp later = java.sql.Timestamp.from(Instant.now().plusSeconds(3600));
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update(
                "update oauth2_authorization set refresh_token_expires_at = ?, access_token_expires_at = ?, " +
                    "authorization_code_expires_at = ? where registered_client_id = ?",
                twoDaysAgo,
                later,
                twoDaysAgo,
                registeredClientId
            )
        );

        mcpAuthorizationService.removeExpired();

        String rows = "select count(*) from oauth2_authorization where registered_client_id = ?";
        assertThat(jdbcTemplate.queryForObject(rows, Integer.class, registeredClientId)).isEqualTo(1);
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());
    }

    @Test
    void aClientWhoseConsentWasRemovedStaysListedWhileItHoldsATokenThatWorks() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        authorize(clientId, "jdl:read");
        String registeredClientId = registeredClientRepository.findByClientId(clientId).getId();
        // A denied scope upgrade removes the consent, and leaves the earlier authorization
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update("delete from oauth2_authorization_consent where registered_client_id = ?", registeredClientId)
        );

        mockMvc
            .perform(get("/api/account/mcp-authorizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.clientId == '" + clientId + "')].scopes[0]").value("jdl:read"));
    }

    @Test
    void authorizationLeftAtTheConsentPageIsRemovedAfterADay() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        // The user gets to the consent page and closes the tab: the row holds a state, but no code or token
        consentState(clientId, "jdl:read", Pkce.create(), login());
        String registeredClientId = registeredClientRepository.findByClientId(clientId).getId();
        String rows = "select count(*) from oauth2_authorization where registered_client_id = ?";
        assertThat(jdbcTemplate.queryForObject(rows, Integer.class, registeredClientId)).isEqualTo(1);

        mcpAuthorizationService.removeExpired();
        assertThat(jdbcTemplate.queryForObject(rows, Integer.class, registeredClientId)).isEqualTo(1);

        java.sql.Timestamp twoDaysAgo = java.sql.Timestamp.from(Instant.now().minus(2, java.time.temporal.ChronoUnit.DAYS));
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update(
                "update oauth2_authorization set created_at = ? where registered_client_id = ?",
                twoDaysAgo,
                registeredClientId
            )
        );
        mcpAuthorizationService.removeExpired();
        assertThat(jdbcTemplate.queryForObject(rows, Integer.class, registeredClientId)).isZero();
    }

    @Test
    void revokingSignsOutAtOnceEvenAfterARequestInBetween() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        String registeredClientId = registeredClientRepository.findByClientId(clientId).getId();
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());

        // A request validated after the eviction but before the commit would cache the row as active again: the
        // cache is evicted only once the delete is committed.
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            mcpAuthorizationService.revoke("user", registeredClientId);
            // On another thread, so outside this transaction: the delete is not committed yet
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                int inBetween = executor
                    .submit(() ->
                        mockMvc
                            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
                            .andReturn()
                            .getResponse()
                            .getStatus()
                    )
                    .get(30, TimeUnit.SECONDS);
                assertThat(inBetween).isEqualTo(200);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                executor.shutdownNow();
            }
        });
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void authorizationWithoutScopeIsRefusedWithInvalidScope() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Pkce pkce = Pkce.create();
        MvcResult result = mockMvc
            .perform(
                get("/oauth2/authorize")
                    .queryParam("response_type", "code")
                    .queryParam("client_id", clientId)
                    .queryParam("redirect_uri", REDIRECT_URI)
                    .queryParam("state", "client-state")
                    .queryParam("code_challenge", pkce.challenge())
                    .queryParam("code_challenge_method", "S256")
                    .queryParam("resource", RESOURCE)
                    .session(login())
            )
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents redirect = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        assertThat(redirect.getHost()).isEqualTo("127.0.0.1");
        assertThat(redirect.getQueryParams().getFirst("error")).isEqualTo("invalid_scope");
        assertThat(redirect.getQueryParams().getFirst("state")).isEqualTo("client-state");
    }

    @Test
    void authorizationWithoutScopeNorRedirectUriGoesToTheOnlyCallback() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Pkce pkce = Pkce.create();
        MvcResult result = mockMvc
            .perform(
                get("/oauth2/authorize")
                    .queryParam("response_type", "code")
                    .queryParam("client_id", clientId)
                    .queryParam("state", "client-state")
                    .queryParam("code_challenge", pkce.challenge())
                    .queryParam("code_challenge_method", "S256")
                    .queryParam("resource", RESOURCE)
                    .session(login())
            )
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents redirect = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        assertThat(redirect.toUriString()).startsWith(REDIRECT_URI);
        assertThat(redirect.getQueryParams().getFirst("error")).isEqualTo("invalid_scope");
        assertThat(redirect.getQueryParams().getFirst("state")).isEqualTo("client-state");
        assertThat(redirect.getQueryParams().getFirst("iss")).isNotNull();
    }

    @Test
    void websiteTokenIsRefusedOnMcp() throws Exception {
        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + websiteToken()))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenForAnotherAudienceIsRefused() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read");
        JsonNode claims = decodeClaims(tokens.accessToken());
        Instant now = Instant.now();
        String forged = new NimbusJwtEncoder(mcpJwkSource)
            .encode(
                JwtEncoderParameters.from(
                    JwsHeader.with(SignatureAlgorithm.RS256).keyId(mcpSigningKey.getKeyID()).build(),
                    JwtClaimsSet.builder()
                        .issuer(ISSUER)
                        .subject("user")
                        .audience(List.of("https://other.example/mcp"))
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(600))
                        .claim("scope", List.of("jdl:read"))
                        .claim(ActiveAuthorizationValidator.AUTHORIZATION_ID_CLAIM, claims.get("aid").asString())
                        .build()
                )
            )
            .getTokenValue();
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + forged)).andExpect(status().isUnauthorized());
    }

    @Test
    void pkceIsRequired() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        MockHttpSession session = login();
        MvcResult result = mockMvc
            .perform(
                get("/oauth2/authorize")
                    .session(session)
                    .queryParam("response_type", "code")
                    .queryParam("client_id", clientId)
                    .queryParam("redirect_uri", REDIRECT_URI)
                    .queryParam("scope", "jdl:read")
                    .queryParam("state", "s1")
            )
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents redirect = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        assertThat(redirect.getQueryParams().getFirst("error")).isEqualTo("invalid_request");
        assertThat(decode(redirect.getQueryParams().getFirst("iss"))).isEqualTo(ISSUER);
    }

    @Test
    void codeWithoutVerifierIsRefused() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Pkce pkce = Pkce.create();
        String code = authorizationCode(clientId, "jdl:read", pkce, login());
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("redirect_uri", REDIRECT_URI)
                    .param("client_id", clientId)
                    .param("code_verifier", Pkce.create().verifier())
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_grant"));
    }

    @Test
    void anotherResourceIsRefused() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        mockMvc
            .perform(
                get("/oauth2/authorize")
                    .queryParam("response_type", "code")
                    .queryParam("client_id", clientId)
                    .queryParam("redirect_uri", REDIRECT_URI)
                    .queryParam("scope", "jdl:read")
                    .queryParam("resource", "https://other.example/mcp")
                    .queryParam("state", "s1")
            )
            .andExpect(status().isFound())
            .andExpect(
                header().string(
                    HttpHeaders.LOCATION,
                    org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.startsWith(REDIRECT_URI + "?error=invalid_target"),
                        org.hamcrest.Matchers.containsString("&state=s1"),
                        org.hamcrest.Matchers.containsString("&iss=")
                    )
                )
            );
        // Without a callback the client registered, the error cannot be redirected: it is answered here
        mockMvc
            .perform(
                get("/oauth2/authorize")
                    .queryParam("response_type", "code")
                    .queryParam("client_id", clientId)
                    .queryParam("redirect_uri", "http://127.0.0.1:9999/other")
                    .queryParam("scope", "jdl:read")
                    .queryParam("resource", "https://other.example/mcp")
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_target"));
    }

    @Test
    void denyingConsentRedirectsWithAccessDenied() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        MockHttpSession session = login();
        String state = consentState(clientId, "jdl:read", Pkce.create(), session);
        MvcResult denied = mockMvc
            .perform(
                post("/oauth2/authorize")
                    .session(session)
                    .param("client_id", clientId)
                    .param("state", state)
                    .param("consent_action", "deny")
            )
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents redirect = UriComponentsBuilder.fromUriString(denied.getResponse().getRedirectedUrl()).build();
        assertThat(redirect.getQueryParams().getFirst("error")).isEqualTo("access_denied");
        assertThat(redirect.getQueryParams().getFirst("state")).isEqualTo("client-state");
    }

    @Test
    void anonymousUserIsSentToTheLoginPage() throws Exception {
        String clientId = register("jdl:read").get("client_id").asString();
        Pkce pkce = Pkce.create();
        mockMvc
            .perform(authorizeRequest(clientId, "jdl:read", pkce).header(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE))
            .andExpect(status().is3xxRedirection())
            .andExpect(header().string(HttpHeaders.LOCATION, "/login"));
        mockMvc.perform(get("/login")).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordStaysOnTheLoginPage() throws Exception {
        mockMvc
            .perform(post("/login").with(csrf()).param("username", "user").param("password", "wrong"))
            .andExpect(status().is3xxRedirection())
            .andExpect(header().string(HttpHeaders.LOCATION, "/login?error"));
    }

    @Test
    void clientIdMetadataDocument() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String clientId = "http://127.0.0.1:" + port + "/client.json";
        Map<String, byte[]> documents = new HashMap<>();
        documents.put(
            "/client.json",
            (
                "{\"client_id\":\"" +
                clientId +
                "\",\"client_name\":\"Metadata Client\",\"redirect_uris\":[\"" +
                REDIRECT_URI +
                "\"]}"
            ).getBytes(StandardCharsets.UTF_8)
        );
        documents.put(
            "/mismatch.json",
            ("{\"client_id\":\"https://elsewhere.example/client.json\",\"redirect_uris\":[\"" + REDIRECT_URI + "\"]}").getBytes(
                StandardCharsets.UTF_8
            )
        );
        server.createContext("/", exchange -> {
            byte[] body = documents.get(exchange.getRequestURI().getPath());
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        try {
            Tokens tokens = authorize(clientId, "jdl:read");
            mockMvc
                .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.login").value("user"));

            mockMvc
                .perform(
                    authorizeRequest("http://127.0.0.1:" + port + "/mismatch.json", "jdl:read", Pkce.create()).header(
                        HttpHeaders.ACCEPT,
                        MediaType.TEXT_HTML_VALUE
                    )
                )
                .andExpect(status().isBadRequest());
        } finally {
            server.stop(0);
        }
    }

    // --- helpers ---

    private static String registration(String redirectUri, String scope) {
        return (
            "{\"client_name\":\"Test client\",\"redirect_uris\":[\"" +
            redirectUri +
            "\"],\"token_endpoint_auth_method\":\"none\"," +
            "\"grant_types\":[\"authorization_code\",\"refresh_token\"],\"response_types\":[\"code\"]" +
            (scope != null ? ",\"scope\":\"" + scope + "\"" : "") +
            "}"
        );
    }

    private JsonNode register(String scope) throws Exception {
        MvcResult result = mockMvc
            .perform(post("/oauth2/register").contentType(MediaType.APPLICATION_JSON).content(registration(REDIRECT_URI, scope)))
            .andExpect(status().isCreated())
            .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    private MockHttpSession login() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc
            .perform(post("/login").session(session).with(csrf()).param("username", "user").param("password", "user"))
            .andExpect(status().is3xxRedirection());
        return session;
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder authorizeRequest(
        String clientId,
        String scope,
        Pkce pkce
    ) {
        return get("/oauth2/authorize")
            .queryParam("response_type", "code")
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", REDIRECT_URI)
            .queryParam("scope", scope)
            .queryParam("state", "client-state")
            .queryParam("code_challenge", pkce.challenge())
            .queryParam("code_challenge_method", "S256")
            .queryParam("resource", RESOURCE);
    }

    /** Starts an authorization and returns the state the consent page must send back. */
    private String consentState(String clientId, String scope, Pkce pkce, MockHttpSession session) throws Exception {
        MvcResult result = mockMvc
            .perform(authorizeRequest(clientId, scope, pkce).session(session))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents consent = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        assertThat(consent.getPath()).isEqualTo("/oauth2/consent");
        String state = decode(consent.getQueryParams().getFirst("state"));
        mockMvc
            .perform(
                get("/oauth2/consent")
                    .session(session)
                    .param("client_id", decode(consent.getQueryParams().getFirst("client_id")))
                    .param("scope", decode(consent.getQueryParams().getFirst("scope")))
                    .param("state", state)
            )
            .andExpect(status().isOk());
        return state;
    }

    private String authorizationCode(String clientId, String scope, Pkce pkce, MockHttpSession session) throws Exception {
        String state = consentState(clientId, scope, pkce, session);
        var consent = post("/oauth2/authorize").session(session).param("client_id", clientId).param("state", state);
        for (String s : scope.split(" ")) {
            consent.param("scope", s);
        }
        MvcResult result = mockMvc.perform(consent).andExpect(status().is3xxRedirection()).andReturn();
        UriComponents redirect = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        assertThat(redirect.getHost()).isEqualTo("127.0.0.1");
        assertThat(redirect.getQueryParams().getFirst("state")).isEqualTo("client-state");
        assertThat(decode(redirect.getQueryParams().getFirst("iss"))).isEqualTo(ISSUER);
        return decode(redirect.getQueryParams().getFirst("code"));
    }

    private Tokens authorize(String clientId, String scope) throws Exception {
        Pkce pkce = Pkce.create();
        String code = authorizationCode(clientId, scope, pkce, login());
        MvcResult result = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("redirect_uri", REDIRECT_URI)
                    .param("client_id", clientId)
                    .param("code_verifier", pkce.verifier())
                    .param("resource", RESOURCE)
            )
            .andExpect(status().isOk())
            .andReturn();
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        assertThat(body.has("refresh_token")).isTrue();
        return new Tokens(body.get("access_token").asString(), body.get("refresh_token").asString());
    }

    private String websiteToken() throws Exception {
        MvcResult result = mockMvc
            .perform(
                post("/api/authenticate").contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"user\",\"password\":\"user\"}")
            )
            .andExpect(status().isOk())
            .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString()).get("id_token").asString();
    }

    private static JsonNode decodeClaims(String jwt) {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static String decode(String value) {
        return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private record Tokens(String accessToken, String refreshToken) {}

    private record Pkce(String verifier, String challenge) {
        static Pkce create() throws Exception {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return new Pkce(verifier, Base64.getUrlEncoder().withoutPadding().encodeToString(digest));
        }
    }
}
