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
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationCode;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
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

    static final String ACCESS_TABLE = "mcp_retired_access_token";

    /** How a consent stores each approved scope among its authorities. */
    private static final String SCOPE_AUTHORITY_PREFIX = "SCOPE_";

    private final OAuth2AuthorizationService delegate;

    private final JdbcTemplate jdbcTemplate;

    private final TransactionTemplate transactions;

    /**
     * The refresh token a token request presented, and the authorization it was found in: {authorization id, token}.
     * Set by {@link #findByToken}, read by the {@link #save} of the same request.
     */
    private final ThreadLocal<String[]> presentedRefreshToken = new ThreadLocal<>();

    /**
     * The ID of the authorization a lookup of this request found in the store. Its save must not insert it again once
     * a revocation deleted it: the consent page saves the authorization it read at the start of the request.
     */
    private final ThreadLocal<String> loadedAuthorizationId = new ThreadLocal<>();

    public RefreshTokenReplayGuard(OAuth2AuthorizationService delegate, JdbcTemplate jdbcTemplate, TransactionTemplate transactions) {
        this.delegate = delegate;
        this.jdbcTemplate = jdbcTemplate;
        this.transactions = transactions;
    }

    @Override
    public void save(OAuth2Authorization authorization) {
        String[] presented = presentedRefreshToken.get();
        presentedRefreshToken.remove();
        boolean loaded = authorization.getId().equals(loadedAuthorizationId.get());
        loadedAuthorizationId.remove();
        Boolean saved = transactions.execute(status -> saveInTransaction(authorization, presented, loaded));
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
     *     gives tokens once;</li>
     *     <li>any other save of an authorization this request read from the store, and that a revocation deleted
     *     since, does not insert it again: a consent approval is refused, and the consent it saved just before goes
     *     too; a revocation has nothing left to do;</li>
     *     <li>a new authorization that already holds a code was granted without the consent page, from the consent
     *     the request read: it first takes the user's grant lock (see {@link McpGrantLock}), which a revocation of the
     *     user's grants takes too, and the consent must still cover its scopes, or the save is refused. Whatever the
     *     isolation level, a revocation either commits first, and the consent is gone, or waits and deletes this grant
     *     too.</li>
     * </ul>
     * A revoked access token ends its whole grant: a refresh must not bring back a token the client revoked.
     *
     * @return false when the save is refused
     */
    private boolean saveInTransaction(OAuth2Authorization authorization, String[] presented, boolean loaded) {
        boolean fromStoredConsent = !loaded && grantedFromStoredConsent(authorization);
        if (fromStoredConsent && !McpGrantLock.lock(jdbcTemplate, authorization.getPrincipalName())) {
            throw consentRevoked(authorization);
        }
        String id = authorization.getId();
        boolean stored = !jdbcTemplate
            .queryForList("select id from oauth2_authorization where id = ? for update", String.class, id)
            .isEmpty();
        OAuth2Authorization existing = stored ? delegate.findById(id) : null;
        String presentedToken = presented != null && presented[0].equals(id) ? presented[1] : null;
        boolean rotation = presentedToken != null && !presentedToken.equals(refreshTokenValue(authorization));
        if (loaded && existing == null && !rotation && !exchangesCode(authorization, null)) {
            if (isAccessTokenInvalidated(authorization) || isRefreshTokenInvalidated(authorization)) {
                // A revocation that another one, or the account page, got to first
                return true;
            }
            log.warn(
                "An authorization of client {} for {} was revoked while it was being saved: refused",
                authorization.getRegisteredClientId(),
                authorization.getPrincipalName()
            );
            deleteConsent(authorization);
            return false;
        }
        if (rotation) {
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
            // Revoked at the revocation endpoint: the grant ends, and its access tokens stop working at once
            removeInTransaction(existing);
            return true;
        }
        String previous = refreshTokenValue(existing);
        if (previous != null && !previous.equals(refreshTokenValue(authorization))) {
            // Remembered, so that its use after the rotation is seen as a replay
            retire(TABLE, previous, existing.getRefreshToken().getToken().getExpiresAt(), id);
        }
        String previousAccess = accessTokenValue(existing);
        if (previousAccess != null && !previousAccess.equals(accessTokenValue(authorization))) {
            // A replaced access token still passes validation until it expires: a revocation of it must find its grant
            retire(ACCESS_TABLE, previousAccess, existing.getAccessToken().getToken().getExpiresAt(), id);
        }
        // Expired retired tokens are left to the hourly cleanup (McpAuthorizationService.removeExpired): deleting them
        // here, under this authorization's lock, could deadlock with a revocation of another grant
        delegate.save(authorization);
        if (fromStoredConsent && existing == null && !consentCovers(authorization)) {
            // Rolls the insert back
            throw consentRevoked(authorization);
        }
        return true;
    }

    private static OAuth2AuthenticationException consentRevoked(OAuth2Authorization authorization) {
        log.warn(
            "The consent of client {} for {} was revoked while an authorization was being granted from it: refused",
            authorization.getRegisteredClientId(),
            authorization.getPrincipalName()
        );
        return new OAuth2AuthenticationException(
            new OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, "The consent was revoked while the authorization was being granted", null)
        );
    }

    /** A new authorization with an unused code and no token: the authorization request reused a stored consent. */
    private static boolean grantedFromStoredConsent(OAuth2Authorization authorization) {
        OAuth2Authorization.Token<OAuth2AuthorizationCode> code = authorization.getToken(OAuth2AuthorizationCode.class);
        return code != null && !code.isInvalidated() && authorization.getAccessToken() == null;
    }

    /** Locks the consent of this client and user, and tells whether it covers the scopes of the authorization. */
    private boolean consentCovers(OAuth2Authorization authorization) {
        List<String> authorities = jdbcTemplate.queryForList(
            "select authorities from oauth2_authorization_consent where registered_client_id = ? and principal_name = ? for update",
            String.class,
            authorization.getRegisteredClientId(),
            authorization.getPrincipalName()
        );
        if (authorities.isEmpty() || authorities.get(0) == null) {
            return false;
        }
        Set<String> consented = Arrays.stream(authorities.get(0).split(","))
            .map(String::trim)
            .filter(authority -> authority.startsWith(SCOPE_AUTHORITY_PREFIX))
            .map(authority -> authority.substring(SCOPE_AUTHORITY_PREFIX.length()))
            .collect(Collectors.toSet());
        return consented.containsAll(authorization.getAuthorizedScopes());
    }

    /** Remembers a replaced token by its hash until it would have expired. */
    private void retire(String table, String token, Instant tokenExpiresAt, String authorizationId) {
        Instant expiresAt = tokenExpiresAt != null ? tokenExpiresAt : Instant.now().plus(90, ChronoUnit.DAYS);
        try {
            jdbcTemplate.update(
                "insert into " + table + " (token_hash, authorization_id, expires_at) values (?, ?, ?)",
                hash(token),
                authorizationId,
                Timestamp.from(expiresAt)
            );
        } catch (DuplicateKeyException e) {
            // Two refreshes with the same token at once: the first one already retired it
        }
    }

    /**
     * Whether this save issues tokens for an authorization code: the code is marked used, and the access token is a
     * new one. A save that only marks tokens revoked keeps the stored access token.
     */
    private static boolean exchangesCode(OAuth2Authorization authorization, OAuth2Authorization existing) {
        OAuth2Authorization.Token<OAuth2AuthorizationCode> code = authorization.getToken(OAuth2AuthorizationCode.class);
        // A revocation marks the access token invalidated; a code exchange issues a valid one
        if (code == null || !code.isInvalidated() || authorization.getAccessToken() == null || isAccessTokenInvalidated(authorization)) {
            return false;
        }
        String issued = authorization.getAccessToken().getToken().getTokenValue();
        return (
            existing == null || existing.getAccessToken() == null || !issued.equals(existing.getAccessToken().getToken().getTokenValue())
        );
    }

    /** The ID of the authorization the last lookup of this request found in the store, or null. */
    String loadedAuthorizationId() {
        return loadedAuthorizationId.get();
    }

    @Override
    public void remove(OAuth2Authorization authorization) {
        transactions.executeWithoutResult(status -> removeInTransaction(authorization));
    }

    private void removeInTransaction(OAuth2Authorization authorization) {
        // The authorization row before its retired tokens, the order every path takes them in
        jdbcTemplate.queryForList("select id from oauth2_authorization where id = ? for update", String.class, authorization.getId());
        jdbcTemplate.update("delete from " + TABLE + " where authorization_id = ?", authorization.getId());
        jdbcTemplate.update("delete from " + ACCESS_TABLE + " where authorization_id = ?", authorization.getId());
        delegate.remove(authorization);
    }

    @Override
    public OAuth2Authorization findById(String id) {
        return transactions.execute(status -> delegate.findById(id));
    }

    /**
     * A miss on a refresh token, in a refresh request, that matches a rotated refresh token revokes its authorization.
     * A miss on an access token, or a token of unknown type, that a refresh replaced finds its authorization, holding
     * that token: a revocation of it then ends the grant, and an introspection sees the token the resource server still
     * accepts.
     */
    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
        presentedRefreshToken.remove();
        loadedAuthorizationId.remove();
        OAuth2Authorization found = transactions.execute(status -> findByTokenInTransaction(token, tokenType));
        if (found != null) {
            loadedAuthorizationId.set(found.getId());
            if (token != null && OAuth2TokenType.REFRESH_TOKEN.equals(tokenType)) {
                presentedRefreshToken.set(new String[] { found.getId(), token });
            }
        }
        return found;
    }

    private OAuth2Authorization findByTokenInTransaction(String token, OAuth2TokenType tokenType) {
        OAuth2Authorization found = delegate.findByToken(token, tokenType);
        if (found != null || token == null) {
            return found;
        }
        if (tokenType == null || OAuth2TokenType.ACCESS_TOKEN.equals(tokenType)) {
            return findByReplacedAccessToken(token);
        }
        // Only a refresh request: a revocation or introspection of a token of unknown type comes from any client, and
        // must not revoke another client's grant
        if (!OAuth2TokenType.REFRESH_TOKEN.equals(tokenType)) {
            return null;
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
     * The authorization of an access token that a refresh replaced, with that token in place of the current one. The
     * endpoint that asked checks that it belongs to the calling client, and a revocation saves it with the token marked
     * invalidated, which ends the grant (see {@link #saveInTransaction}).
     */
    private OAuth2Authorization findByReplacedAccessToken(String token) {
        List<Map.Entry<String, Instant>> rows = jdbcTemplate.query(
            "select authorization_id, expires_at from " + ACCESS_TABLE + " where token_hash = ? and expires_at >= ?",
            (resultSet, row) -> Map.entry(resultSet.getString("authorization_id"), resultSet.getTimestamp("expires_at").toInstant()),
            hash(token),
            Timestamp.from(Instant.now())
        );
        if (rows.isEmpty()) {
            return null;
        }
        OAuth2Authorization authorization = delegate.findById(rows.get(0).getKey());
        if (authorization == null || authorization.getAccessToken() == null) {
            return null;
        }
        OAuth2AccessToken current = authorization.getAccessToken().getToken();
        Instant expiresAt = rows.get(0).getValue();
        // Its own claims, not the current token's: introspection reports these. The token is one this server issued
        // (its hash was retired here), so its payload is read without checking the signature again.
        com.nimbusds.jwt.JWTClaimsSet claims;
        try {
            claims = com.nimbusds.jwt.JWTParser.parse(token).getJWTClaimsSet();
        } catch (java.text.ParseException e) {
            log.warn("A replaced access token of authorization {} could not be read", authorization.getId());
            return null;
        }
        Set<String> scopes = scopesOf(claims);
        Instant issuedAt = claims.getIssueTime() == null ? null : claims.getIssueTime().toInstant();
        OAuth2AccessToken replaced = new OAuth2AccessToken(current.getTokenType(), token, issuedAt, expiresAt, scopes);
        Map<String, Object> currentClaims = authorization.getAccessToken().getClaims();
        return OAuth2Authorization.from(authorization)
            .token(replaced, metadata -> {
                if (currentClaims != null) {
                    metadata.put(
                        OAuth2Authorization.Token.CLAIMS_METADATA_NAME,
                        replacedClaims(currentClaims, claims, scopes, issuedAt, expiresAt)
                    );
                }
            })
            .build();
    }

    /** The scopes a JWT access token grants, from its {@code scope} claim (a list, or a space-separated string). */
    private static Set<String> scopesOf(com.nimbusds.jwt.JWTClaimsSet claims) {
        Object scope = claims.getClaim("scope");
        if (scope instanceof java.util.Collection<?> values) {
            return values.stream().map(String::valueOf).collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        }
        if (scope instanceof String value && !value.isBlank()) {
            return Arrays.stream(value.trim().split("\\s+")).collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        }
        return Set.of();
    }

    /**
     * The current token's claims, with those that differ between two tokens of one grant (issue time, expiry, ID,
     * scopes) taken from the replaced token. The other claims (issuer, subject, audience, client) are the same, and keep
     * the types the store gives them.
     */
    private static Map<String, Object> replacedClaims(
        Map<String, Object> currentClaims,
        com.nimbusds.jwt.JWTClaimsSet claims,
        Set<String> scopes,
        Instant issuedAt,
        Instant expiresAt
    ) {
        Map<String, Object> replaced = new java.util.LinkedHashMap<>(currentClaims);
        putOrRemove(replaced, "iat", issuedAt);
        putOrRemove(replaced, "exp", expiresAt);
        putOrRemove(replaced, "nbf", claims.getNotBeforeTime() == null ? null : claims.getNotBeforeTime().toInstant());
        putOrRemove(replaced, "jti", claims.getJWTID());
        if (currentClaims.get("scope") instanceof String) {
            replaced.put("scope", String.join(" ", scopes));
        } else {
            replaced.put("scope", scopes);
        }
        return replaced;
    }

    private static void putOrRemove(Map<String, Object> claims, String name, Object value) {
        if (value == null) {
            claims.remove(name);
        } else {
            claims.put(name, value);
        }
    }

    private void deleteConsent(OAuth2Authorization authorization) {
        jdbcTemplate.update(
            "delete from oauth2_authorization_consent where registered_client_id = ? and principal_name = ?",
            authorization.getRegisteredClientId(),
            authorization.getPrincipalName()
        );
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
        deleteConsent(authorization);
    }

    private static boolean isAccessTokenInvalidated(OAuth2Authorization authorization) {
        return authorization.getAccessToken() != null && authorization.getAccessToken().isInvalidated();
    }

    private static boolean isRefreshTokenInvalidated(OAuth2Authorization authorization) {
        return authorization.getRefreshToken() != null && authorization.getRefreshToken().isInvalidated();
    }

    private static String accessTokenValue(OAuth2Authorization authorization) {
        if (authorization == null || authorization.getAccessToken() == null) {
            return null;
        }
        return authorization.getAccessToken().getToken().getTokenValue();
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
