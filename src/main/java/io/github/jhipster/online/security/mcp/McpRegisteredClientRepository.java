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

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Stores MCP clients through a delegate (the JDBC repository) and applies {@link McpClientPolicy} to each one it saves.
 * <p>
 * A client ID that is an HTTPS URL is resolved from its client ID metadata document. The document is fetched again
 * when the stored copy is older than the cache time to live. The time of the last successful fetch is kept in
 * {@code client_id_issued_at}, which this class writes itself because the JDBC repository never updates it.
 * <p>
 * When a refresh fails for a temporary reason (network error, timeout, HTTP 5xx, too many fetches at once), the stored
 * client is still used for up to {@link #STALE_FALLBACK} after its copy expired, so that a slow or busy metadata host
 * does not sign out a client that already works. A refused document is never replaced by the stored copy.
 * <p>
 * The client and its fetch time are written in one transaction. Two first requests for the same new client can both
 * fetch its document; the one that saves second finds the client the other one saved and uses it.
 */
public class McpRegisteredClientRepository implements RegisteredClientRepository {

    private static final Logger LOG = LoggerFactory.getLogger(McpRegisteredClientRepository.class);

    /** How long, after its copy expired, a stored client is still used while refreshes fail for a temporary reason. */
    static final Duration STALE_FALLBACK = Duration.ofDays(1);

    private final RegisteredClientRepository delegate;

    private final JdbcOperations jdbc;

    private final McpClientPolicy policy;

    private final ClientMetadataDocumentFetcher fetcher;

    private final Duration cacheTimeToLive;

    private final Clock clock;

    private final TransactionOperations transactions;

    /**
     * @param fetcher {@code null} when client ID metadata documents are disabled.
     */
    public McpRegisteredClientRepository(
        RegisteredClientRepository delegate,
        JdbcOperations jdbc,
        McpClientPolicy policy,
        ClientMetadataDocumentFetcher fetcher,
        Duration cacheTimeToLive,
        TransactionOperations transactions
    ) {
        this(delegate, jdbc, policy, fetcher, cacheTimeToLive, transactions, Clock.systemUTC());
    }

    McpRegisteredClientRepository(
        RegisteredClientRepository delegate,
        JdbcOperations jdbc,
        McpClientPolicy policy,
        ClientMetadataDocumentFetcher fetcher,
        Duration cacheTimeToLive,
        TransactionOperations transactions,
        Clock clock
    ) {
        this.delegate = delegate;
        this.jdbc = jdbc;
        this.policy = policy;
        this.fetcher = fetcher;
        this.cacheTimeToLive = cacheTimeToLive;
        this.clock = clock;
        this.transactions = transactions;
    }

    @Override
    public void save(RegisteredClient registeredClient) {
        delegate.save(policy.apply(registeredClient));
    }

    /** Whether this client ID is the URL of a client metadata document that this server fetches. */
    public boolean isMetadataDocumentClient(String clientId) {
        return fetcher != null && fetcher.isMetadataUrl(clientId);
    }

    @Override
    public RegisteredClient findById(String id) {
        return delegate.findById(id);
    }

    @Override
    public RegisteredClient findByClientId(String clientId) {
        RegisteredClient existing = delegate.findByClientId(clientId);
        if (fetcher == null || !fetcher.isMetadataUrl(clientId)) {
            return existing;
        }
        Instant now = clock.instant();
        Instant lastFetch = existing == null ? null : existing.getClientIdIssuedAt();
        if (lastFetch != null && lastFetch.plus(cacheTimeToLive).isAfter(now)) {
            return existing;
        }
        RegisteredClient fetched;
        try {
            fetched = fetcher.fetch(clientId, existing != null ? existing.getId() : UUID.randomUUID().toString());
        } catch (ClientMetadataDocumentFetcher.InvalidClientMetadataException e) {
            if (e.isTemporary() && lastFetch != null && lastFetch.plus(cacheTimeToLive).plus(STALE_FALLBACK).isAfter(now)) {
                LOG.warn("Could not refresh client ID metadata document {}, using the stored copy: {}", clientId, e.getMessage());
                return existing;
            }
            LOG.info("Refused client ID metadata document {}: {}", clientId, e.getMessage());
            return null;
        }
        try {
            transactions.executeWithoutResult(status -> {
                if (existing != null && supersededSince(existing.getId(), lastFetch)) {
                    // Another request refreshed this client after this one read it: its copy is newer, keep it
                    LOG.debug("Client {} was refreshed by a concurrent request", clientId);
                    return;
                }
                save(fetched);
                int updated = jdbc.update(
                    "update oauth2_registered_client set client_id_issued_at = ? where id = ?",
                    Timestamp.from(now),
                    fetched.getId()
                );
                if (updated != 1) {
                    LOG.warn("Stored the fetch time of client {} on {} rows instead of 1", clientId, updated);
                }
            });
        } catch (IllegalArgumentException | DataIntegrityViolationException e) {
            // Another request saved this new client first (the JDBC repository checks that the client ID is unique,
            // and the database enforces it): use the client it saved.
            RegisteredClient saved = existing == null ? delegate.findByClientId(clientId) : null;
            if (saved == null) {
                throw e;
            }
            LOG.debug("Client {} was saved by a concurrent request", clientId);
            return saved;
        }
        return delegate.findByClientId(clientId);
    }

    /** Locks the client's row, and tells whether its stored fetch time is no longer the one this request read. */
    private boolean supersededSince(String id, Instant lastFetch) {
        List<Timestamp> stored = jdbc.queryForList(
            "select client_id_issued_at from oauth2_registered_client where id = ? for update",
            Timestamp.class,
            id
        );
        if (stored.isEmpty()) {
            return false;
        }
        Timestamp fetchedAt = stored.get(0);
        return fetchedAt != null && (lastFetch == null || fetchedAt.toInstant().isAfter(lastFetch));
    }
}
