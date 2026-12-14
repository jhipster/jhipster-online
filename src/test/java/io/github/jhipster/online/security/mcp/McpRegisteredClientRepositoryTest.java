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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.jhipster.online.config.ApplicationProperties;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class McpRegisteredClientRepositoryTest {

    private static final String CLIENT_ID = "https://client.example.com/metadata.json";

    private static final Duration TTL = Duration.ofHours(1);

    private final Instant start = Instant.parse("2026-12-07T10:00:00Z");

    private MutableClock clock;

    private ClientMetadataDocumentFetcher fetcher;

    private McpRegisteredClientRepository repository;

    private JdbcLikeRepository store;

    private JdbcOperations jdbc;

    private final AtomicInteger transactionsRun = new AtomicInteger();

    private boolean inTransaction;

    /** Each write and whether it ran inside the transaction. */
    private final java.util.List<String> writes = new java.util.ArrayList<>();

    private final TransactionOperations transactions = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            transactionsRun.incrementAndGet();
            inTransaction = true;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                inTransaction = false;
            }
        }
    };

    @BeforeEach
    void setUp() {
        clock = new MutableClock(start);
        fetcher = mock(ClientMetadataDocumentFetcher.class);
        when(fetcher.isMetadataUrl(CLIENT_ID)).thenReturn(true);
        when(fetcher.fetch(anyString(), anyString())).thenAnswer(invocation -> client(invocation.getArgument(1), clock.instant()));
        store = new JdbcLikeRepository();
        jdbc = mock(JdbcOperations.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(invocation -> {
            Object[] args = invocation.getArguments();
            writes.add("fetch time" + (inTransaction ? " in transaction" : ""));
            store.setIssuedAt((String) args[2], ((Timestamp) args[1]).toInstant());
            return 1;
        });
        when(jdbc.queryForList(anyString(), org.mockito.ArgumentMatchers.eq(Timestamp.class), any(Object[].class))).thenAnswer(
            invocation -> {
                RegisteredClient stored = store.findById((String) invocation.getArguments()[2]);
                return stored == null ? java.util.List.of() : java.util.List.of(Timestamp.from(stored.getClientIdIssuedAt()));
            }
        );
        repository = new McpRegisteredClientRepository(
            store,
            jdbc,
            new McpClientPolicy(new ApplicationProperties.Mcp()),
            fetcher,
            TTL,
            transactions,
            clock
        );
    }

    @Test
    void refetchesOncePerTimeToLiveAndStoresTheFetchTime() {
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull();
        verify(fetcher, times(1)).fetch(anyString(), anyString());

        clock.set(start.plus(Duration.ofMinutes(90)));
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull();
        verify(fetcher, times(2)).fetch(anyString(), anyString());
        assertThat(store.findByClientId(CLIENT_ID).getClientIdIssuedAt()).isEqualTo(start.plus(Duration.ofMinutes(90)));

        clock.set(start.plus(Duration.ofMinutes(100)));
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull();
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull();
        verify(fetcher, times(2)).fetch(anyString(), anyString());
    }

    @Test
    void keepsTheStoredClientWhenARefreshFailsForATemporaryReason() {
        RegisteredClient first = repository.findByClientId(CLIENT_ID);
        doThrow(ClientMetadataDocumentFetcher.InvalidClientMetadataException.temporary("the client metadata document took too long", null))
            .when(fetcher)
            .fetch(anyString(), anyString());

        clock.set(start.plus(Duration.ofHours(2)));
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull().extracting(RegisteredClient::getId).isEqualTo(first.getId());

        clock.set(start.plus(TTL).plus(McpRegisteredClientRepository.STALE_FALLBACK).minusSeconds(1));
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull();

        clock.set(start.plus(TTL).plus(McpRegisteredClientRepository.STALE_FALLBACK).plusSeconds(1));
        assertThat(repository.findByClientId(CLIENT_ID)).isNull();
    }

    @Test
    void refusesTheStoredClientWhenItsDocumentIsRefused() {
        repository.findByClientId(CLIENT_ID);
        doThrow(new ClientMetadataDocumentFetcher.InvalidClientMetadataException("the client metadata document returned HTTP 404"))
            .when(fetcher)
            .fetch(anyString(), anyString());

        clock.set(start.plus(Duration.ofHours(2)));
        assertThat(repository.findByClientId(CLIENT_ID)).isNull();
    }

    @Test
    void refusesAnUnknownClientWhoseDocumentCannotBeFetched() {
        doThrow(ClientMetadataDocumentFetcher.InvalidClientMetadataException.temporary("the client metadata server is down", null))
            .when(fetcher)
            .fetch(anyString(), anyString());
        assertThat(repository.findByClientId(CLIENT_ID)).isNull();
    }

    @Test
    void savesTheClientAndItsFetchTimeInOneTransaction() {
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull();
        assertThat(transactionsRun).hasValue(1);
        assertThat(writes).containsExactly("client in transaction", "fetch time in transaction");
    }

    @Test
    void aRefreshThatAnotherRefreshOvertookKeepsTheNewerCopy() {
        repository.findByClientId(CLIENT_ID);
        clock.set(start.plus(Duration.ofHours(2)));
        String id = store.findByClientId(CLIENT_ID).getId();
        // While this refresh downloads the old document, another request stores the new one
        doAnswer(invocation -> {
            store.save(
                RegisteredClient.from(client(id, clock.instant()))
                    .redirectUris(uris -> {
                        uris.clear();
                        uris.add("https://client.example.com/new");
                    })
                    .build()
            );
            store.setIssuedAt(id, clock.instant().plusSeconds(1));
            return client(invocation.getArgument(1), clock.instant());
        })
            .when(fetcher)
            .fetch(anyString(), anyString());

        assertThat(repository.findByClientId(CLIENT_ID).getRedirectUris()).containsExactly("https://client.example.com/new");
        assertThat(store.findByClientId(CLIENT_ID).getRedirectUris()).containsExactly("https://client.example.com/new");
        assertThat(store.findByClientId(CLIENT_ID).getClientIdIssuedAt()).isEqualTo(clock.instant().plusSeconds(1));
    }

    @Test
    void usesTheClientThatAConcurrentFirstRequestSaved() {
        // While this request fetches the document, another one fetches it too and saves the client first, with
        // another random ID: saving this one then breaks the unique client ID.
        doAnswer(invocation -> {
            store.save(client("saved-by-the-other-request", clock.instant()));
            return client(invocation.getArgument(1), clock.instant());
        })
            .when(fetcher)
            .fetch(anyString(), anyString());
        assertThat(repository.findByClientId(CLIENT_ID))
            .isNotNull()
            .extracting(RegisteredClient::getId)
            .isEqualTo("saved-by-the-other-request");
    }

    @Test
    void aFetchTimeThatMatchesNoRowDoesNotFail() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        assertThat(repository.findByClientId(CLIENT_ID)).isNotNull();
    }

    @Test
    void doesNotFetchOtherClients() {
        assertThat(repository.findByClientId("dynamically-registered")).isNull();
        verify(fetcher, never()).fetch(anyString(), anyString());
    }

    private static RegisteredClient client(String id, Instant issuedAt) {
        return RegisteredClient.withId(id)
            .clientId(CLIENT_ID)
            .clientIdIssuedAt(issuedAt)
            .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("https://client.example.com/callback")
            .scope("jdl:read")
            .build();
    }

    /** Like the JDBC repository, an update keeps the stored {@code client_id_issued_at}. */
    private final class JdbcLikeRepository implements RegisteredClientRepository {

        private final Map<String, RegisteredClient> byId = new HashMap<>();

        @Override
        public void save(RegisteredClient client) {
            writes.add("client" + (inTransaction ? " in transaction" : ""));
            RegisteredClient sameClientId = findByClientId(client.getClientId());
            if (sameClientId != null && !sameClientId.getId().equals(client.getId())) {
                throw new IllegalArgumentException("Registered client must be unique. Found duplicate client identifier");
            }
            RegisteredClient stored = byId.get(client.getId());
            if (stored != null) {
                client = RegisteredClient.from(client).clientIdIssuedAt(stored.getClientIdIssuedAt()).build();
            }
            byId.put(client.getId(), client);
        }

        void setIssuedAt(String id, Instant issuedAt) {
            byId.put(id, RegisteredClient.from(byId.get(id)).clientIdIssuedAt(issuedAt).build());
        }

        @Override
        public RegisteredClient findById(String id) {
            return byId.get(id);
        }

        @Override
        public RegisteredClient findByClientId(String clientId) {
            return byId
                .values()
                .stream()
                .filter(c -> c.getClientId().equals(clientId))
                .findFirst()
                .orElse(null);
        }
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}
