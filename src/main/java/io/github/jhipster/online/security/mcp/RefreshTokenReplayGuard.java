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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Detects a refresh token that is used again after it was rotated, and then revokes the whole authorization: the
 * current access and refresh tokens of that grant stop working, as OAuth 2.1 (section 4.3.1) asks of servers that
 * rotate refresh tokens. A rotated token is remembered by its SHA-256 hash until it would have expired.
 * <p>
 * Must run inside a transaction (see {@link TransactionalAuthorizationStores}).
 */
public class RefreshTokenReplayGuard implements OAuth2AuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenReplayGuard.class);

    static final String TABLE = "mcp_retired_refresh_token";

    private final OAuth2AuthorizationService delegate;

    private final JdbcTemplate jdbcTemplate;

    private final Consumer<String> onRevoked;

    /** @param onRevoked told the ID of each authorization this guard revokes, so caches can forget it at once */
    public RefreshTokenReplayGuard(OAuth2AuthorizationService delegate, JdbcTemplate jdbcTemplate, Consumer<String> onRevoked) {
        this.delegate = delegate;
        this.jdbcTemplate = jdbcTemplate;
        this.onRevoked = onRevoked;
    }

    @Override
    public void save(OAuth2Authorization authorization) {
        OAuth2Authorization existing = delegate.findById(authorization.getId());
        String previous = refreshTokenValue(existing);
        if (previous != null && !previous.equals(refreshTokenValue(authorization))) {
            OAuth2RefreshToken token = existing.getRefreshToken().getToken();
            Instant expiresAt = token.getExpiresAt() != null ? token.getExpiresAt() : Instant.now().plus(90, ChronoUnit.DAYS);
            try {
                jdbcTemplate.update(
                    "insert into " + TABLE + " (token_hash, authorization_id, expires_at) values (?, ?, ?)",
                    hash(previous),
                    authorization.getId(),
                    Timestamp.from(expiresAt)
                );
            } catch (DuplicateKeyException e) {
                // Two refreshes with the same token at once: the first one already retired it.
            }
        }
        jdbcTemplate.update("delete from " + TABLE + " where expires_at < ?", Timestamp.from(Instant.now()));
        delegate.save(authorization);
        if (isAccessTokenInvalidated(authorization) && existing != null && !isAccessTokenInvalidated(existing)) {
            // Revoked at the revocation endpoint: the access token must stop working now, not when the cache expires.
            String id = authorization.getId();
            afterCommit(() -> onRevoked.accept(id));
        }
    }

    @Override
    public void remove(OAuth2Authorization authorization) {
        jdbcTemplate.update("delete from " + TABLE + " where authorization_id = ?", authorization.getId());
        delegate.remove(authorization);
    }

    @Override
    public OAuth2Authorization findById(String id) {
        return delegate.findById(id);
    }

    /**
     * A miss on a refresh token, or on a token of unknown type (revocation and introspection without a hint), that
     * matches a rotated refresh token revokes its authorization.
     */
    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        OAuth2Authorization found = delegate.findByToken(token, tokenType);
        if (found != null || token == null || (tokenType != null && !OAuth2TokenType.REFRESH_TOKEN.equals(tokenType))) {
            return found;
        }
        List<String> replayed = jdbcTemplate.queryForList(
            "select authorization_id from " + TABLE + " where token_hash = ? and expires_at >= ?",
            String.class,
            hash(token),
            Timestamp.from(Instant.now())
        );
        for (String authorizationId : replayed) {
            OAuth2Authorization authorization = delegate.findById(authorizationId);
            if (authorization != null) {
                log.warn(
                    "A rotated refresh token of client {} for {} was used again: the authorization is revoked",
                    authorization.getRegisteredClientId(),
                    authorization.getPrincipalName()
                );
                remove(authorization);
                // The token leaked: the client must ask the user's consent again, as after a revocation on the
                // account page.
                jdbcTemplate.update(
                    "delete from oauth2_authorization_consent where registered_client_id = ? and principal_name = ?",
                    authorization.getRegisteredClientId(),
                    authorization.getPrincipalName()
                );
                afterCommit(() -> onRevoked.accept(authorizationId));
            }
        }
        return null;
    }

    /** Runs the action once the current transaction commits, or now without one. */
    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
            new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            }
        );
    }

    private static boolean isAccessTokenInvalidated(OAuth2Authorization authorization) {
        return authorization.getAccessToken() != null && authorization.getAccessToken().isInvalidated();
    }

    private static String refreshTokenValue(OAuth2Authorization authorization) {
        if (authorization == null || authorization.getRefreshToken() == null) {
            return null;
        }
        return authorization.getRefreshToken().getToken().getTokenValue();
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
