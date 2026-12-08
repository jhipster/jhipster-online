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
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;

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

    /**
     * @param fetcher {@code null} when client ID metadata documents are disabled.
     */
    public McpRegisteredClientRepository(
        RegisteredClientRepository delegate,
        JdbcOperations jdbc,
        McpClientPolicy policy,
        ClientMetadataDocumentFetcher fetcher,
        Duration cacheTimeToLive
    ) {
        this(delegate, jdbc, policy, fetcher, cacheTimeToLive, Clock.systemUTC());
    }

    McpRegisteredClientRepository(
        RegisteredClientRepository delegate,
        JdbcOperations jdbc,
        McpClientPolicy policy,
        ClientMetadataDocumentFetcher fetcher,
        Duration cacheTimeToLive,
        Clock clock
    ) {
        this.delegate = delegate;
        this.jdbc = jdbc;
        this.policy = policy;
        this.fetcher = fetcher;
        this.cacheTimeToLive = cacheTimeToLive;
        this.clock = clock;
    }

    @Override
    public void save(RegisteredClient registeredClient) {
        delegate.save(policy.apply(registeredClient));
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
        save(fetched);
        jdbc.update("update oauth2_registered_client set client_id_issued_at = ? where id = ?", Timestamp.from(now), fetched.getId());
        return delegate.findByClientId(clientId);
    }
}
