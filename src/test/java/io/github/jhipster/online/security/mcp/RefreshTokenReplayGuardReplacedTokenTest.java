/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 * <p>
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.jhipster.online.security.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.PlainHeader;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A replaced access token is found with its own claims, not those of the token that replaced it. */
class RefreshTokenReplayGuardReplacedTokenTest {

    @Test
    @SuppressWarnings("unchecked")
    void aReplacedAccessTokenKeepsItsOwnScopesAndIssueTime() throws Exception {
        Instant oldIssued = Instant.now().minus(10, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant oldExpires = oldIssued.plus(1, ChronoUnit.HOURS);
        String replacedToken = new PlainJWT(
            new PlainHeader(),
            new JWTClaimsSet.Builder()
                .subject("jane")
                .jwtID("old-jti")
                .issueTime(Date.from(oldIssued))
                .expirationTime(Date.from(oldExpires))
                .claim("scope", List.of("jdl:read", "jdl:write"))
                .build()
        ).serialize();

        Instant newIssued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        OAuth2AccessToken current = new OAuth2AccessToken(
            OAuth2AccessToken.TokenType.BEARER,
            "current-token",
            newIssued,
            newIssued.plus(1, ChronoUnit.HOURS),
            Set.of("jdl:read")
        );
        Map<String, Object> currentClaims = Map.of(
            "sub",
            "jane",
            "jti",
            "new-jti",
            "iat",
            newIssued,
            "exp",
            newIssued.plus(1, ChronoUnit.HOURS),
            "scope",
            Set.of("jdl:read")
        );
        RegisteredClient client = RegisteredClient.withId("client")
            .clientId("client")
            .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("http://localhost/callback")
            .build();
        OAuth2Authorization authorization = OAuth2Authorization.withRegisteredClient(client)
            .id("authorization")
            .principalName("jane")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .token(current, metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, currentClaims))
            .build();

        OAuth2AuthorizationService delegate = mock(OAuth2AuthorizationService.class);
        when(delegate.findById("authorization")).thenReturn(authorization);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(RefreshTokenReplayGuard.hash(replacedToken)), any())).thenReturn(
            List.of(Map.entry("authorization", oldExpires))
        );
        RefreshTokenReplayGuard guard = new RefreshTokenReplayGuard(
            delegate,
            jdbcTemplate,
            new TransactionTemplate(mock(PlatformTransactionManager.class))
        );

        OAuth2Authorization found = guard.findByToken(replacedToken, OAuth2TokenType.ACCESS_TOKEN);

        OAuth2Authorization.Token<OAuth2AccessToken> token = found.getAccessToken();
        assertThat(token.getToken().getTokenValue()).isEqualTo(replacedToken);
        assertThat(token.getToken().getScopes()).containsExactlyInAnyOrder("jdl:read", "jdl:write");
        assertThat(token.getToken().getIssuedAt()).isEqualTo(oldIssued);
        assertThat(token.getClaims()).containsEntry("jti", "old-jti").containsEntry("iat", oldIssued).containsEntry("exp", oldExpires);
        assertThat((java.util.Collection<String>) token.getClaims().get("scope")).containsExactlyInAnyOrder("jdl:read", "jdl:write");
        assertThat(token.getClaims()).containsEntry("sub", "jane");
    }
}
