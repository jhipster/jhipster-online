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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.github.jhipster.online.config.ApplicationProperties;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The fetcher connects to the address it checked, never to a second resolution of the host name. */
class ClientMetadataDocumentFetcherTest {

    private static final String DOCUMENT = "{\"client_id\":\"x\"}";

    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private final List<String> hostHeaders = new CopyOnWriteArrayList<>();

    private static ApplicationProperties.Mcp.ClientMetadata properties() {
        ApplicationProperties.Mcp.ClientMetadata properties = new ApplicationProperties.Mcp.ClientMetadata();
        properties.setTimeout(Duration.ofSeconds(2));
        properties.setMaxBytes(1024);
        return properties;
    }

    private void handle(HttpExchange exchange, int status, String body, boolean chunked) throws IOException {
        hostHeaders.add(exchange.getRequestHeaders().getFirst("Host"));
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, chunked ? 0 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private HttpServer server(int status, String body, boolean chunked) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/", exchange -> handle(exchange, status, body, chunked));
        server.start();
        return server;
    }

    @Test
    void connectsToThePinnedAddressAndSendsTheHostName() throws Exception {
        HttpServer server = server(200, DOCUMENT, false);
        try {
            int port = server.getAddress().getPort();
            // metadata.invalid never resolves: the request can only reach the server through the pinned address.
            byte[] body = new ClientMetadataDocumentFetcher(properties()).get(
                URI.create("http://metadata.invalid:" + port + "/client.json"),
                LOOPBACK
            );
            assertThat(new String(body, StandardCharsets.UTF_8)).isEqualTo(DOCUMENT);
            assertThat(hostHeaders).containsExactly("metadata.invalid:" + port);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void readsChunkedBodiesAndEnforcesTheLimits() throws Exception {
        HttpServer chunked = server(200, DOCUMENT, true);
        HttpServer large = server(200, "x".repeat(2000), false);
        HttpServer largeChunked = server(200, "x".repeat(2000), true);
        HttpServer notFound = server(404, "", false);
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(properties());
        try {
            assertThat(new String(fetcher.get(uri(chunked), LOOPBACK), StandardCharsets.UTF_8)).isEqualTo(DOCUMENT);
            assertThatThrownBy(() -> fetcher.get(uri(large), LOOPBACK)).hasMessageContaining("larger than 1024 bytes");
            assertThatThrownBy(() -> fetcher.get(uri(largeChunked), LOOPBACK)).hasMessageContaining("larger than 1024 bytes");
            assertThatThrownBy(() -> fetcher.get(uri(notFound), LOOPBACK)).hasMessageContaining("HTTP 404");
        } finally {
            for (HttpServer s : List.of(chunked, large, largeChunked, notFound)) {
                s.stop(0);
            }
        }
    }

    @Test
    void aFullSetOfFetchSlotsIsNotRememberedAsAFailureOfTheClient() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        insecure.setTimeout(Duration.ofSeconds(10));
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure);
        CountDownLatch arrived = new CountDownLatch(ClientMetadataDocumentFetcher.MAX_CONCURRENT_FETCHES);
        CountDownLatch release = new CountDownLatch(1);
        HttpServer slow = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        slow.setExecutor(Executors.newCachedThreadPool());
        slow.createContext("/", exchange -> {
            arrived.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            handle(exchange, 404, "", false);
        });
        slow.start();
        ExecutorService clients = Executors.newFixedThreadPool(ClientMetadataDocumentFetcher.MAX_CONCURRENT_FETCHES);
        String base = "http://127.0.0.1:" + slow.getAddress().getPort();
        try {
            for (int i = 0; i < ClientMetadataDocumentFetcher.MAX_CONCURRENT_FETCHES; i++) {
                String clientId = base + "/busy-" + i + ".json";
                clients.submit(() -> {
                    try {
                        fetcher.fetch(clientId, "id");
                    } catch (ClientMetadataDocumentFetcher.InvalidClientMetadataException e) {
                        // 404 once released
                    }
                });
            }
            assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
            String waiting = base + "/waiting.json";
            assertThatThrownBy(() -> fetcher.fetch(waiting, "id")).hasMessageContaining("too many client metadata documents");

            release.countDown();
            clients.shutdown();
            assertThat(clients.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            // Once the load ends, the client that had to wait is fetched at once instead of being refused for a minute
            assertThatThrownBy(() -> fetcher.fetch(waiting, "id")).hasMessageContaining("HTTP 404");
        } finally {
            release.countDown();
            clients.shutdownNow();
            slow.stop(0);
        }
    }

    @Test
    void tellsTemporaryFailuresFromRefusedDocuments() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure);
        HttpServer notFound = server(404, "", false);
        HttpServer unavailable = server(503, "", false);
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                // The second attempt is answered from the cache of recent failures, which must keep the kind of failure
                assertThatThrownBy(() -> fetcher.fetch(local(notFound), "id")).isInstanceOfSatisfying(
                    ClientMetadataDocumentFetcher.InvalidClientMetadataException.class,
                    e -> assertThat(e.isTemporary()).isFalse()
                );
                assertThatThrownBy(() -> fetcher.fetch(local(unavailable), "id")).isInstanceOfSatisfying(
                    ClientMetadataDocumentFetcher.InvalidClientMetadataException.class,
                    e -> assertThat(e.isTemporary()).isTrue()
                );
            }
        } finally {
            notFound.stop(0);
            unavailable.stop(0);
        }
    }

    @Test
    void rateLimitsAndTimeoutsAreTemporary() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure);
        for (int status : new int[] { 408, 425, 429, 500, 502 }) {
            HttpServer server = server(status, "", false);
            try {
                assertThatThrownBy(() -> fetcher.fetch(local(server), "id"))
                    .as("HTTP %d", status)
                    .isInstanceOfSatisfying(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class, e ->
                        assertThat(e.isTemporary()).isTrue()
                    );
            } finally {
                server.stop(0);
            }
        }
        for (int status : new int[] { 400, 401, 403, 404, 410 }) {
            HttpServer server = server(status, "", false);
            try {
                assertThatThrownBy(() -> fetcher.fetch(local(server), "id"))
                    .as("HTTP %d", status)
                    .isInstanceOfSatisfying(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class, e ->
                        assertThat(e.isTemporary()).isFalse()
                    );
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    void refusesHostsThatResolveToPrivateAddresses() {
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(properties());
        assertThatThrownBy(() -> fetcher.fetch("https://localhost/client.json", "id")).hasMessageContaining("not public");
    }

    @Test
    void checksTheCertificateAgainstTheHostNameNotTheAddress(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("server.p12");
        Process keytool = new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
            "-genkeypair",
            "-alias",
            "server",
            "-keyalg",
            "EC",
            "-dname",
            "CN=metadata.test",
            "-ext",
            "SAN=dns:metadata.test",
            "-validity",
            "2",
            "-storetype",
            "PKCS12",
            "-keystore",
            keystore.toString(),
            "-storepass",
            "changeit"
        )
            .redirectErrorStream(true)
            .start();
        assertThat(keytool.waitFor()).as(new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).isZero();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(keystore.toFile())) {
            store.load(in, "changeit".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, "changeit".toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keys.getKeyManagers(), null, null);
        SSLContext clientContext = SSLContext.getInstance("TLS");
        clientContext.init(null, trust.getTrustManagers(), null);

        HttpsServer server = HttpsServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        server.createContext("/", exchange -> handle(exchange, 200, DOCUMENT, false));
        server.start();
        try {
            int port = server.getAddress().getPort();
            ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(properties(), clientContext.getSocketFactory());
            byte[] body = fetcher.get(URI.create("https://metadata.test:" + port + "/client.json"), LOOPBACK);
            assertThat(new String(body, StandardCharsets.UTF_8)).isEqualTo(DOCUMENT);
            // A certificate for another host is a refusal, not a temporary failure: the domain may have changed hands
            assertThatThrownBy(() ->
                fetcher.get(URI.create("https://other.test:" + port + "/client.json"), LOOPBACK)
            ).isInstanceOfSatisfying(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class, e -> {
                assertThat(e).hasMessageContaining("certificate");
                assertThat(e.isTemporary()).isFalse();
            });
        } finally {
            server.stop(0);
        }
    }

    private static String local(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/client.json";
    }

    private static URI uri(HttpServer server) {
        return URI.create("http://metadata.invalid:" + server.getAddress().getPort() + "/client.json");
    }

    /** A server that answers every connection with these raw bytes. */
    private static java.net.ServerSocket rawServer(String response) throws IOException {
        java.net.ServerSocket server = new java.net.ServerSocket(0, 50, LOOPBACK);
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try (java.net.Socket socket = server.accept()) {
                    socket.getInputStream().read(new byte[4096]);
                    socket.getOutputStream().write(response.getBytes(StandardCharsets.ISO_8859_1));
                    socket.getOutputStream().flush();
                } catch (IOException e) {
                    // closed
                }
            }
        });
        return server;
    }

    @Test
    void malformedAnswersAreRefusedDocuments() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure);
        for (String response : List.of(
            "HTTP/1.1 200 OK\r\nContent-Length: -5\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n1\r\nx\r\n7fffffffffffffff\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n",
            // Data after a chunk instead of the line break that ends it
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\n{}junk\r\n0\r\n\r\n",
            "garbage\r\n\r\n"
        )) {
            try (java.net.ServerSocket server = rawServer(response)) {
                // Refused, not temporary: a temporary failure would let the repository keep serving a stored copy
                assertThatThrownBy(() ->
                    fetcher.fetch("http://127.0.0.1:" + server.getLocalPort() + "/client-" + response.hashCode() + ".json", "id")
                )
                    .as(response)
                    .isInstanceOfSatisfying(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class, e ->
                        assertThat(e.isTemporary()).as(response).isFalse()
                    );
            }
        }
        assertThatThrownBy(() -> fetcher.fetch("https://example.com./client.json", "id"))
            .isInstanceOf(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class)
            .hasMessageContaining("dot");
    }

    @Test
    void aChunkedResponseMustReachItsEnd() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure);
        String chunk = Integer.toHexString(DOCUMENT.getBytes(StandardCharsets.UTF_8).length) + "\r\n" + DOCUMENT + "\r\n";
        // Closed right after the last chunk's size line: the message may have been cut short
        try (java.net.ServerSocket server = rawServer("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" + chunk + "0\r\n")) {
            assertThatThrownBy(() ->
                fetcher.get(URI.create("http://127.0.0.1:" + server.getLocalPort() + "/client.json"), LOOPBACK)
            ).isInstanceOfSatisfying(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class, e ->
                assertThat(e.isTemporary()).isTrue()
            );
        }
        // A complete response, with or without trailers, is read
        for (String end : List.of("0\r\n\r\n", "0\r\nX-Checksum: abc\r\n\r\n")) {
            try (java.net.ServerSocket server = rawServer("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" + chunk + end)) {
                assertThat(
                    new String(
                        fetcher.get(URI.create("http://127.0.0.1:" + server.getLocalPort() + "/client.json"), LOOPBACK),
                        StandardCharsets.UTF_8
                    )
                ).isEqualTo(DOCUMENT);
            }
        }
    }

    @Test
    void aSlowDnsLookupEndsAtTheDeadline() {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        insecure.setTimeout(Duration.ofMillis(300));
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure) {
            @Override
            InetAddress[] lookup(String host) throws java.net.UnknownHostException {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new java.net.UnknownHostException(host);
            }
        };
        long start = System.nanoTime();

        assertThatThrownBy(() -> fetcher.fetch("http://slow-dns.test/client.json", "id")).isInstanceOfSatisfying(
            ClientMetadataDocumentFetcher.InvalidClientMetadataException.class,
            e -> {
                assertThat(e.isTemporary()).isTrue();
                assertThat(e).hasMessageContaining("in time");
            }
        );
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void aCancelledLookupIsNotRememberedAsAFailureOfTheClient() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        insecure.setTimeout(Duration.ofSeconds(10));
        java.util.concurrent.CountDownLatch lookupStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger lookups = new java.util.concurrent.atomic.AtomicInteger();
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure) {
            @Override
            InetAddress[] lookup(String host) throws java.net.UnknownHostException {
                if (lookups.incrementAndGet() == 1) {
                    lookupStarted.countDown();
                    try {
                        Thread.sleep(5_000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                throw new java.net.UnknownHostException(host);
            }
        };
        String clientId = "http://cancelled.test/client.json";
        java.util.concurrent.atomic.AtomicReference<Throwable> first = new java.util.concurrent.atomic.AtomicReference<>();
        Thread caller = Thread.ofVirtual().start(() -> {
            try {
                fetcher.fetch(clientId, "id");
            } catch (Throwable e) {
                first.set(e);
            }
        });
        assertThat(lookupStarted.await(5, TimeUnit.SECONDS)).isTrue();
        caller.interrupt();
        caller.join(Duration.ofSeconds(5));
        assertThat(first.get()).hasMessageContaining("interrupted");

        // The next request for the same client looks it up again instead of getting the cancellation back
        assertThatThrownBy(() -> fetcher.fetch(clientId, "id")).hasMessageContaining("could not be resolved");
        assertThat(lookups.get()).isEqualTo(2);
    }

    @Test
    void lookupsThatOutliveTheirDeadlineStillCountAgainstTheDnsLimit() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        insecure.setTimeout(Duration.ofMillis(100));
        java.util.concurrent.CountDownLatch resolverAnswers = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger finished = new java.util.concurrent.atomic.AtomicInteger();
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure) {
            @Override
            InetAddress[] lookup(String host) throws java.net.UnknownHostException {
                // Like a blocked native resolver: an interrupt does not end the wait
                boolean answered = false;
                while (!answered) {
                    try {
                        answered = resolverAnswers.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        // keep waiting
                    }
                }
                finished.incrementAndGet();
                throw new java.net.UnknownHostException(host);
            }
        };
        try {
            for (int i = 0; i < ClientMetadataDocumentFetcher.MAX_DNS_LOOKUPS; i++) {
                String clientId = "http://stuck-" + i + ".test/client.json";
                assertThatThrownBy(() -> fetcher.fetch(clientId, "id")).hasMessageContaining("in time");
            }

            // Every fetch slot is free again, but the resolver is not: the next lookup is not started
            assertThatThrownBy(() -> fetcher.fetch("http://next.test/client.json", "id")).isInstanceOfSatisfying(
                ClientMetadataDocumentFetcher.InvalidClientMetadataException.class,
                e -> {
                    assertThat(e.isTemporary()).isTrue();
                    assertThat(e).hasMessageContaining("being resolved");
                }
            );
        } finally {
            // Released whatever happens above: the stuck lookups ignore interrupts and would never end otherwise
            resolverAnswers.countDown();
        }

        // Once the stuck lookups end, the same client is looked up again: the busy resolver was not its failure
        long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (finished.get() < ClientMetadataDocumentFetcher.MAX_DNS_LOOKUPS && System.nanoTime() < until) {
            Thread.sleep(10);
        }
        Thread.sleep(50);
        assertThatThrownBy(() -> fetcher.fetch("http://next.test/client.json", "id")).hasMessageContaining("could not be resolved");
    }

    @Test
    void headerBytesAreCountedAsSent() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure);
        // 4,100 lines of 2 characters: 16,400 bytes with their CRLF, over the limit, but 8,200 without them
        String response = "HTTP/1.1 200 OK\r\n" + "x:\r\n".repeat(4100) + "Content-Length: 2\r\n\r\n{}";
        try (java.net.ServerSocket server = rawServer(response)) {
            assertThatThrownBy(() ->
                fetcher.fetch("http://127.0.0.1:" + server.getLocalPort() + "/headers.json", "id")
            ).hasMessageContaining("too many headers");
        }
    }

    @Test
    void membersWithTheWrongTypeAreRefused() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        insecure.setMaxBytes(64 * 1024);
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure);
        java.util.Map<String, String> members = java.util.Map.of(
            "token_endpoint_auth_method",
            "5",
            "grant_types",
            "\"authorization_code\"",
            "response_types",
            "\"code\"",
            "client_name",
            "[\"x\"]"
        );
        java.util.Map<String, String> served = new java.util.concurrent.ConcurrentHashMap<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/", exchange -> handle(exchange, 200, served.get(exchange.getRequestURI().getPath()), false));
        server.start();
        try {
            for (var member : members.entrySet()) {
                String path = "/" + member.getKey() + ".json";
                String clientId = "http://127.0.0.1:" + server.getAddress().getPort() + path;
                served.put(
                    path,
                    "{\"client_id\":\"" +
                        clientId +
                        "\",\"redirect_uris\":[\"http://127.0.0.1/cb\"],\"" +
                        member.getKey() +
                        "\":" +
                        member.getValue() +
                        "}"
                );
                assertThatThrownBy(() -> fetcher.fetch(clientId, "id"))
                    .as(member.getKey())
                    .isInstanceOfSatisfying(ClientMetadataDocumentFetcher.InvalidClientMetadataException.class, e -> {
                        assertThat(e).hasMessageContaining(member.getKey() + " must be");
                        assertThat(e.isTemporary()).isFalse();
                    });
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void theHostStandingForAMissingNameIsCheckedAsAName() throws Exception {
        ApplicationProperties.Mcp.ClientMetadata insecure = properties();
        insecure.setAllowInsecure(true);
        // Every host resolves to the local server
        ClientMetadataDocumentFetcher fetcher = new ClientMetadataDocumentFetcher(insecure) {
            @Override
            InetAddress[] lookup(String host) {
                return new InetAddress[] { LOOPBACK };
            }
        };
        String host = String.join(".", java.util.Collections.nCopies(4, "a".repeat(60)));
        java.util.concurrent.atomic.AtomicReference<String> body = new java.util.concurrent.atomic.AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/", exchange -> handle(exchange, 200, body.get(), false));
        server.start();
        try {
            String clientId = "http://" + host + ":" + server.getAddress().getPort() + "/client.json";
            body.set("{\"client_id\":\"" + clientId + "\",\"redirect_uris\":[\"http://127.0.0.1/cb\"]}");

            assertThatThrownBy(() -> fetcher.fetch(clientId, "id")).hasMessageContaining("client_name is longer than");
        } finally {
            server.stop(0);
        }
    }
}
