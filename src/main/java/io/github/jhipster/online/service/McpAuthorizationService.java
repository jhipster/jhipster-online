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

package io.github.jhipster.online.service;

import io.github.jhipster.online.security.mcp.McpGrantLock;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The MCP clients a user allowed, for the account page: list them, revoke them, and clean up expired rows.
 */
@Service
public class McpAuthorizationService {

    private static final Logger LOG = LoggerFactory.getLogger(McpAuthorizationService.class);

    /** A client registered but never used, or not used for that long, is removed. */
    static final long UNUSED_CLIENT_RETENTION_DAYS = 30;

    private final JdbcTemplate jdbcTemplate;

    public McpAuthorizationService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** How Spring Authorization Server marks a revoked token in its stored metadata. */
    private static final String INVALIDATED = "%\"metadata.token.invalidated\":true%";

    /**
     * An authorization {@code a} that holds a token or a sign-in code that still works: not revoked (at the revocation
     * endpoint, or after a refresh token replay), not expired. An access token replaced by a refresh still works until
     * it expires, so its retired row counts too. Takes the parameters of {@link #liveParameters}.
     */
    public static final String LIVE_AUTHORIZATION =
        "((a.refresh_token_value is not null and a.refresh_token_expires_at > ? and " +
        "(a.refresh_token_metadata is null or a.refresh_token_metadata not like ?)) or " +
        "(a.access_token_value is not null and a.access_token_expires_at > ? and " +
        "(a.access_token_metadata is null or a.access_token_metadata not like ?)) or " +
        "(a.authorization_code_value is not null and a.authorization_code_expires_at > ? and " +
        "(a.authorization_code_metadata is null or a.authorization_code_metadata not like ?)) or " +
        "exists (select 1 from mcp_retired_access_token r where r.authorization_id = a.id and r.expires_at > ?))";

    /** The parameters of {@link #LIVE_AUTHORIZATION}, in order. */
    public static Object[] liveParameters(Timestamp now) {
        return new Object[] { now, INVALIDATED, now, INVALIDATED, now, INVALIDATED, now };
    }

    /**
     * The clients holding a token or a sign-in code that still works for this user, with the scopes they hold and when
     * they last got a token. Not one whose tokens were all revoked (at the revocation endpoint, or after a refresh token
     * replay) or expired, nor one whose code expired unused. Built from the authorizations, not the consents: a client
     * whose consent was removed (a denied scope upgrade) can still hold a working token, and must stay listed so the
     * user can revoke it.
     */
    @Transactional(readOnly = true)
    public List<McpClientAuthorization> findForUser(String login) {
        Timestamp now = Timestamp.from(java.time.Instant.now());
        Map<String, ClientRow> clients = new LinkedHashMap<>();
        jdbcTemplate.query(
            "select rc.id, rc.client_id, rc.client_name, a.authorized_scopes, a.access_token_issued_at, c.authorities " +
                "from oauth2_authorization a join oauth2_registered_client rc on rc.id = a.registered_client_id " +
                "left join oauth2_authorization_consent c on c.registered_client_id = a.registered_client_id " +
                "and c.principal_name = a.principal_name " +
                "where a.principal_name = ? and " +
                LIVE_AUTHORIZATION +
                " order by rc.client_name, rc.id",
            rs -> {
                ClientRow client = clients.computeIfAbsent(rs.getString("id"), id -> {
                    try {
                        return new ClientRow(id, rs.getString("client_id"), rs.getString("client_name"));
                    } catch (java.sql.SQLException e) {
                        throw new IllegalStateException(e);
                    }
                });
                String authorities = rs.getString("authorities");
                if (authorities != null) {
                    Arrays.stream(authorities.split(","))
                        .map(String::trim)
                        .filter(authority -> authority.startsWith("SCOPE_"))
                        .map(authority -> authority.substring("SCOPE_".length()))
                        .forEach(client.scopes::add);
                }
                String authorizedScopes = rs.getString("authorized_scopes");
                if (authorizedScopes != null) {
                    Arrays.stream(authorizedScopes.split(","))
                        .map(String::trim)
                        .filter(scope -> !scope.isEmpty())
                        .forEach(client.scopes::add);
                }
                Timestamp issued = rs.getTimestamp("access_token_issued_at");
                if (issued != null && (client.lastTokenIssued == null || issued.toInstant().isAfter(client.lastTokenIssued))) {
                    client.lastTokenIssued = issued.toInstant();
                }
            },
            java.util.stream.Stream.concat(java.util.stream.Stream.of(login), Arrays.stream(liveParameters(now))).toArray()
        );
        return clients
            .values()
            .stream()
            .map(client ->
                new McpClientAuthorization(
                    client.id,
                    client.clientId,
                    client.clientName,
                    List.copyOf(client.scopes),
                    client.lastTokenIssued
                )
            )
            .toList();
    }

    private static final class ClientRow {

        private final String id;
        private final String clientId;
        private final String clientName;
        private final java.util.SortedSet<String> scopes = new java.util.TreeSet<>();
        private Instant lastTokenIssued;

        private ClientRow(String id, String clientId, String clientName) {
            this.id = id;
            this.clientId = clientId;
            this.clientName = clientName;
        }
    }

    /**
     * Revokes everything this user gave this client: the consent and every authorization, so its access and refresh
     * tokens stop working.
     *
     * @return whether there was anything to revoke.
     */
    @Transactional
    public boolean revoke(String login, String registeredClientId) {
        // As in revokeAll
        McpGrantLock.lock(jdbcTemplate, login);
        // The authorization rows before their retired tokens, in the order a refresh takes them
        List<String> authorizationIds = jdbcTemplate.queryForList(
            "select id from oauth2_authorization where principal_name = ? and registered_client_id = ? for update",
            String.class,
            login,
            registeredClientId
        );
        authorizationIds.forEach(id -> {
            jdbcTemplate.update("delete from mcp_retired_refresh_token where authorization_id = ?", id);
            jdbcTemplate.update("delete from mcp_retired_access_token where authorization_id = ?", id);
        });
        int authorizations = jdbcTemplate.update(
            "delete from oauth2_authorization where principal_name = ? and registered_client_id = ?",
            login,
            registeredClientId
        );
        int consents = jdbcTemplate.update(
            "delete from oauth2_authorization_consent where principal_name = ? and registered_client_id = ?",
            login,
            registeredClientId
        );
        return authorizations + consents > 0;
    }

    /** Revokes every client of this user: when the account is deleted, its password changes or is reset, or its login changes. */
    @Transactional
    public void revokeAll(String login) {
        // An authorization request that reuses a consent of this user waits until this revocation commits, then finds
        // the consent gone (see RefreshTokenReplayGuard): the delete below cannot miss a grant inserted meanwhile
        McpGrantLock.lock(jdbcTemplate, login);
        // The authorization rows before their retired tokens, in the order a refresh takes them
        jdbcTemplate.queryForList("select id from oauth2_authorization where principal_name = ? for update", String.class, login);
        for (String table : List.of("mcp_retired_refresh_token", "mcp_retired_access_token")) {
            jdbcTemplate.update(
                "delete from " + table + " where authorization_id in (select id from oauth2_authorization where principal_name = ?)",
                login
            );
        }
        jdbcTemplate.update("delete from oauth2_authorization where principal_name = ?", login);
        jdbcTemplate.update("delete from oauth2_authorization_consent where principal_name = ?", login);
    }

    /**
     * Removes authorizations whose tokens all expired more than a day ago, or that never got a code and were created
     * more than a day ago, consents whose client holds no token or code
     * that still works (the ones the account page no longer lists), and clients that no user allowed and that were
     * registered (or last fetched) more than {@value #UNUSED_CLIENT_RETENTION_DAYS} days ago.
     */
    @Scheduled(cron = "0 15 * * * ?")
    @Transactional
    public void removeExpired() {
        Instant now = Instant.now();
        Timestamp dayAgo = Timestamp.from(now.minus(1, ChronoUnit.DAYS));
        // A row left at the consent page (the tab was closed) has no code or token, so no expiry: it goes a day after
        // it was created, and its client can then be removed with the other unused ones.
        int authorizations = jdbcTemplate.update(
            "delete from oauth2_authorization where " +
                // Every expiry it has passed, not only the first one set: access and refresh lifetimes are configured
                // apart, and either can be the longer
                "((refresh_token_expires_at is not null or access_token_expires_at is not null " +
                "or authorization_code_expires_at is not null) " +
                "and (refresh_token_expires_at is null or refresh_token_expires_at < ?) " +
                "and (access_token_expires_at is null or access_token_expires_at < ?) " +
                "and (authorization_code_expires_at is null or authorization_code_expires_at < ?) " +
                // An access token a refresh replaced still works until it expires, and needs its authorization row
                "and not exists (select 1 from mcp_retired_access_token r " +
                "where r.authorization_id = oauth2_authorization.id and r.expires_at > ?)) " +
                "or (refresh_token_expires_at is null and access_token_expires_at is null " +
                "and authorization_code_expires_at is null and created_at < ?)",
            dayAgo,
            dayAgo,
            dayAgo,
            Timestamp.from(now),
            dayAgo
        );
        // A consent is the grant: while it covers the requested scopes, Spring Authorization Server skips the consent
        // page. Once its client holds nothing that works, the account page no longer lists it, so the consent goes too,
        // and the next authorization asks the user again.
        Timestamp nowTimestamp = Timestamp.from(now);
        int consents = jdbcTemplate.update(
            "delete from oauth2_authorization_consent where not exists (select 1 from oauth2_authorization a " +
                "where a.registered_client_id = oauth2_authorization_consent.registered_client_id " +
                "and a.principal_name = oauth2_authorization_consent.principal_name and " +
                LIVE_AUTHORIZATION +
                ")",
            liveParameters(nowTimestamp)
        );
        // Last: authorization rows before retired tokens, the order a refresh takes them in, so the two cannot deadlock
        jdbcTemplate.update("delete from mcp_retired_refresh_token where expires_at < ?", nowTimestamp);
        jdbcTemplate.update("delete from mcp_retired_access_token where expires_at < ?", nowTimestamp);
        int clients = jdbcTemplate.update(
            "delete from oauth2_registered_client where client_id_issued_at < ? " +
                "and id not in (select registered_client_id from oauth2_authorization_consent) " +
                "and id not in (select registered_client_id from oauth2_authorization)",
            Timestamp.from(now.minus(UNUSED_CLIENT_RETENTION_DAYS, ChronoUnit.DAYS))
        );
        if (authorizations + consents + clients > 0) {
            LOG.debug(
                "Removed {} expired MCP authorizations, {} consents with nothing left that works and {} unused MCP clients",
                authorizations,
                consents,
                clients
            );
        }
    }

    /** One client a user allowed. */
    public record McpClientAuthorization(String id, String clientId, String clientName, List<String> scopes, Instant lastUsed) {}
}
