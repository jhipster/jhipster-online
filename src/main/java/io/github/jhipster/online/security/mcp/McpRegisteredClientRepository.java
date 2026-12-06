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

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;

/**
 * Stores MCP clients through a delegate (the JDBC repository) and applies {@link McpClientPolicy} to each one it saves.
 * <p>
 * A client ID that is an HTTPS URL is resolved from its client ID metadata document. The document is fetched again
 * when the stored copy is older than the cache time to live; the time of the last fetch is kept in
 * {@code client_id_issued_at}.
 */
public class McpRegisteredClientRepository implements RegisteredClientRepository {

    private static final Logger LOG = LoggerFactory.getLogger(McpRegisteredClientRepository.class);

    private final RegisteredClientRepository delegate;

    private final McpClientPolicy policy;

    private final ClientMetadataDocumentFetcher fetcher;

    private final Duration cacheTimeToLive;

    /**
     * @param fetcher {@code null} when client ID metadata documents are disabled.
     */
    public McpRegisteredClientRepository(
        RegisteredClientRepository delegate,
        McpClientPolicy policy,
        ClientMetadataDocumentFetcher fetcher,
        Duration cacheTimeToLive
    ) {
        this.delegate = delegate;
        this.policy = policy;
        this.fetcher = fetcher;
        this.cacheTimeToLive = cacheTimeToLive;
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
        if (
            existing != null &&
            existing.getClientIdIssuedAt() != null &&
            existing.getClientIdIssuedAt().plus(cacheTimeToLive).isAfter(Instant.now())
        ) {
            return existing;
        }
        try {
            RegisteredClient fetched = fetcher.fetch(clientId, existing != null ? existing.getId() : UUID.randomUUID().toString());
            save(fetched);
            return delegate.findByClientId(clientId);
        } catch (ClientMetadataDocumentFetcher.InvalidClientMetadataException e) {
            LOG.info("Refused client ID metadata document {}: {}", clientId, e.getMessage());
            return null;
        }
    }
}
