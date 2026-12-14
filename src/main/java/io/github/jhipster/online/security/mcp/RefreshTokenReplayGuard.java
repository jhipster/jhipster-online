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
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Detects a refresh token that is used again after it was rotated, and then revokes the whole authorization: the
 * current access and refresh tokens of that grant stop working, as OAuth 2.1 (section 4.3.1) asks of servers that
 * rotate refresh tokens. A rotated token is remembered by its SHA-256 hash until it would have expired.
 * <p>
 * Two refreshes with the same token at the same moment are a replay too: the save of a rotation locks the
 * authorization row and checks that it still holds the refresh token the request presented. The request that loses
 * revokes the grant and gets {@code invalid_grant}, so a stolen refresh token used at the same time as the real
 * client cannot get past the check.
 * <p>
 * Runs its reads and writes in transactions of its own: the replay is revoked in one that commits before the request
 * is refused. The delegate must join the current transaction (see {@link TransactionalAuthorizationStores}).
 */
public class RefreshTokenReplayGuard implements OAuth2AuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenReplayGuard.class);

    static final String TABLE = "mcp_retired_refresh_token";

    private final OAuth2AuthorizationService delegate;

    private final JdbcTemplate jdbcTemplate;

    private final Consumer<String> onRevoked;

    private final TransactionTemplate transactions;

    /**
     * The refresh token a token request presented, and the authorization it was found in: {authorization id, token}.
     * Set by {@link #findByToken}, read by the {@link #save} of the same request.
     */
    private final ThreadLocal<String[]> presentedRefreshToken = new ThreadLocal<>();

    /**
     * @param onRevoked told the ID of each authorization this guard revokes, so caches can forget it at once
     */
    public RefreshTokenReplayGuard(
        OAuth2AuthorizationService delegate,
        JdbcTemplate jdbcTemplate,
        Consumer<String> onRevoked,
        TransactionTemplate transactions
    ) {
        this.delegate = delegate;
        this.jdbcTemplate = jdbcTemplate;
        this.onRevoked = onRevoked;
        this.transactions = transactions;
    }

    @Override
    public void save(OAuth2Authorization authorization) {
        String[] presented = presentedRefreshToken.get();
        presentedRefreshToken.remove();
        Boolean saved = transactions.execute(status -> saveInTransaction(authorization, presented));
        if (!Boolean.TRUE.equals(saved)) {
            throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT));
        }
    }

    /**
     * Every save of one grant takes its row lock first, so the checks below see what other requests committed:
     * <ul>
     *     <li>a rotation whose refresh token another request rotated first is a replay: the grant is revoked;</li>
     *     <li>a rotation whose refresh token was revoked, or whose grant was deleted, in the meantime is refused, and
     *     the revocation stays;</li>
     *     <li>a code exchange whose code another exchange used first, or whose grant was revoked, is refused: a code
     *     gives tokens once.</li>
     * </ul>
     * A revoked access token ends its whole grant: a refresh must not bring back a token the client revoked.
     *
     * @return false when the save is refused
     */
    private boolean saveInTransaction(OAuth2Authorization authorization, String[] presented) {
        String id = authorization.getId();
        boolean stored = !jdbcTemplate
            .queryForList("select id from oauth2_authorization where id = ? for update", String.class, id)
            .isEmpty();
        OAuth2Authorization existing = stored ? delegate.findById(id) : null;
        String presentedToken = presented != null && presented[0].equals(id) ? presented[1] : null;
        if (presentedToken != null && !presentedToken.equals(refreshTokenValue(authorization))) {
            // A rotation
            if (existing == null) {
                return false;
            }
            if (!presentedToken.equals(refreshTokenValue(existing))) {
                revoke(existing, "was used by two refreshes at once");
                return false;
            }
            if (existing.getRefreshToken().isInvalidated()) {
                return false;
            }
        } else if (exchangesCode(authorization, existing)) {
            OAuth2Authorization.Token<OAuth2AuthorizationCode> code =
                existing == null ? null : existing.getToken(OAuth2AuthorizationCode.class);
            if (code == null || code.isInvalidated()) {
                log.warn(
                    "An authorization code of client {} for {} was used after it was used or revoked: refused",
                    authorization.getRegisteredClientId(),
                    authorization.getPrincipalName()
                );
                return false;
            }
        }
        if (existing != null && isAccessTokenInvalidated(authorization) && !isAccessTokenInvalidated(existing)) {
            // Revoked at the revocation endpoint: the grant ends, and the access token stops working now, not when
            // the cache expires
            removeInTransaction(existing);
            afterCommit(() -> onRevoked.accept(id));
            return true;
        }
        String previous = refreshTokenValue(existing);
        if (previous != null && !previous.equals(refreshTokenValue(authorization))) {
            OAuth2RefreshToken token = existing.getRefreshToken().getToken();
            Instant expiresAt = token.getExpiresAt() != null ? token.getExpiresAt() : Instant.now().plus(90, ChronoUnit.DAYS);
            try {
                jdbcTemplate.update(
                    "insert into " + TABLE + " (token_hash, authorization_id, expires_at) values (?, ?, ?)",
                    hash(previous),
                    id,
                    Timestamp.from(expiresAt)
                );
            } catch (DuplicateKeyException e) {
                // Two refreshes with the same token at once: the first one already retired it.
            }
        }
        jdbcTemplate.update("delete from " + TABLE + " where expires_at < ?", Timestamp.from(Instant.now()));
        delegate.save(authorization);
        return true;
    }

    /**
     * Whether this save issues tokens for an authorization code: the code is marked used, and the access token is a
     * new one. A save that only marks tokens revoked keeps the stored access token.
     */
    private static boolean exchangesCode(OAuth2Authorization authorization, OAuth2Authorization existing) {
        OAuth2Authorization.Token<OAuth2AuthorizationCode> code = authorization.getToken(OAuth2AuthorizationCode.class);
        if (code == null || !code.isInvalidated() || authorization.getAccessToken() == null) {
            return false;
        }
        String issued = authorization.getAccessToken().getToken().getTokenValue();
        return (
            existing == null || existing.getAccessToken() == null || !issued.equals(existing.getAccessToken().getToken().getTokenValue())
        );
    }

    @Override
    public void remove(OAuth2Authorization authorization) {
        transactions.executeWithoutResult(status -> removeInTransaction(authorization));
    }

    private void removeInTransaction(OAuth2Authorization authorization) {
        jdbcTemplate.update("delete from " + TABLE + " where authorization_id = ?", authorization.getId());
        delegate.remove(authorization);
    }

    @Override
    public OAuth2Authorization findById(String id) {
        return transactions.execute(status -> delegate.findById(id));
    }

    /**
     * A miss on a refresh token, in a refresh request, that matches a rotated refresh token revokes its authorization.
     */
    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        presentedRefreshToken.remove();
        OAuth2Authorization found = transactions.execute(status -> findByTokenInTransaction(token, tokenType));
        if (found != null && token != null && OAuth2TokenType.REFRESH_TOKEN.equals(tokenType)) {
            presentedRefreshToken.set(new String[] { found.getId(), token });
        }
        return found;
    }

    private OAuth2Authorization findByTokenInTransaction(String token, OAuth2TokenType tokenType) {
        OAuth2Authorization found = delegate.findByToken(token, tokenType);
        // Only a refresh request: a revocation or introspection of a token of unknown type comes from any client, and
        // must not revoke another client's grant
        if (found != null || token == null || !OAuth2TokenType.REFRESH_TOKEN.equals(tokenType)) {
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
                revoke(authorization, "was used again");
            }
        }
        return null;
    }

    /**
     * Revokes the authorization, and its consent: the token leaked, so the client must ask the user's consent again,
     * as after a revocation on the account page.
     */
    private void revoke(OAuth2Authorization authorization, String reason) {
        log.warn(
            "A rotated refresh token of client {} for {} {}: the authorization is revoked",
            authorization.getRegisteredClientId(),
            authorization.getPrincipalName(),
            reason
        );
        removeInTransaction(authorization);
        jdbcTemplate.update(
            "delete from oauth2_authorization_consent where registered_client_id = ? and principal_name = ?",
            authorization.getRegisteredClientId(),
            authorization.getPrincipalName()
        );
        String authorizationId = authorization.getId();
        afterCommit(() -> onRevoked.accept(authorizationId));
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
