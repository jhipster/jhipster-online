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

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import io.github.jhipster.online.config.ApplicationProperties;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fetches OAuth client ID metadata documents: a client whose {@code client_id} is an HTTPS URL publishes its metadata
 * (name, redirect URIs) at that URL, so it can use the server without registering first.
 * <p>
 * The URL comes from an unauthenticated request, so the fetch is guarded: HTTPS only, no address that is private,
 * loopback, link-local or multicast, no redirects, no proxy, an overall deadline, a size limit, a few downloads at a
 * time, and a short memory of failures. The host is resolved once and the connection goes to the address that was
 * checked, so a DNS server cannot change its answer in between (DNS rebinding); TLS still checks the certificate
 * against the host name.
 */
public class ClientMetadataDocumentFetcher {

    public static final int MAX_CLIENT_ID_LENGTH = 512;

    private final ApplicationProperties.Mcp.ClientMetadata properties;

    private final SSLSocketFactory sslSocketFactory;

    /** Bytes of the status line and headers accepted from a metadata server. */
    static final int MAX_HEADER_BYTES = 16 * 1024;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "client-metadata-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    /** DNS lookups, on threads of their own so that a fetch can stop waiting for one at its deadline. */
    private static final java.util.concurrent.ThreadFactory DNS_LOOKUPS = Thread.ofVirtual().name("client-metadata-dns-", 0).factory();

    /** At most this many documents are downloaded at once, so unauthenticated requests cannot take every thread. */
    static final int MAX_CONCURRENT_FETCHES = 4;

    private final Semaphore concurrentFetches = new Semaphore(MAX_CONCURRENT_FETCHES);

    /**
     * At most this many DNS lookups run at once, counted until each lookup thread ends rather than until its fetch
     * stops waiting: a resolver that does not answer cannot pile up lookups behind the fetch slots.
     */
    static final int MAX_DNS_LOOKUPS = 2 * MAX_CONCURRENT_FETCHES;

    private final Semaphore dnsLookups = new Semaphore(MAX_DNS_LOOKUPS);

    /** A document that failed is not fetched again for a minute. */
    private final Cache<String, InvalidClientMetadataException> recentFailures = CacheBuilder.newBuilder()
        .maximumSize(10_000)
        .expireAfterWrite(Duration.ofMinutes(1))
        .build();

    public ClientMetadataDocumentFetcher(ApplicationProperties.Mcp.ClientMetadata properties) {
        this(properties, (SSLSocketFactory) SSLSocketFactory.getDefault());
    }

    /** With the TLS socket factory to use: tests pass one that trusts their own certificate. */
    ClientMetadataDocumentFetcher(ApplicationProperties.Mcp.ClientMetadata properties, SSLSocketFactory sslSocketFactory) {
        this.properties = properties;
        this.sslSocketFactory = sslSocketFactory;
    }

    /** Whether this client ID is a URL this fetcher handles, rather than an ID this server issued. */
    public boolean isMetadataUrl(String clientId) {
        if (clientId == null || clientId.length() > MAX_CLIENT_ID_LENGTH) {
            return false;
        }
        String lower = clientId.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || (properties.isAllowInsecure() && lower.startsWith("http://"));
    }

    /**
     * Fetches and checks the document at {@code clientId}.
     *
     * @param id the ID to give the registered client, so a refreshed document keeps the same row.
     * @throws InvalidClientMetadataException when the document can't be fetched or is not acceptable.
     */
    public RegisteredClient fetch(String clientId, String id) {
        InvalidClientMetadataException recentFailure = recentFailures.getIfPresent(clientId);
        if (recentFailure != null) {
            throw new InvalidClientMetadataException(recentFailure.getMessage(), recentFailure.isTemporary());
        }
        // This server's own load says nothing about the client's document: a full set of fetch slots is not
        // remembered as a failure of this client.
        if (!concurrentFetches.tryAcquire()) {
            throw InvalidClientMetadataException.temporary("too many client metadata documents are being fetched, retry later", null);
        }
        try {
            return toRegisteredClient(clientId, id, download(clientId));
        } catch (ServerBusyException e) {
            throw e;
        } catch (InvalidClientMetadataException e) {
            recentFailures.put(clientId, e);
            throw e;
        } finally {
            concurrentFetches.release();
        }
    }

    private byte[] download(String clientId) {
        URI uri = checkUrl(clientId);
        // One deadline from the DNS lookup to the last byte: a slow resolver must not hold a fetch slot past it
        long deadline = System.nanoTime() + properties.getTimeout().toNanos();
        try {
            InetAddress address = resolveBefore(uri.getHost(), deadline);
            return get(uri, address, Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
        } catch (InvalidClientMetadataException e) {
            throw e;
        } catch (RuntimeException e) {
            // A malformed answer must end as a refused document, never as a server error.
            throw new InvalidClientMetadataException("the client metadata document could not be read", e);
        }
    }

    private InetAddress resolveBefore(String host, long deadline) {
        // This server's own load, like a full set of fetch slots: temporary
        if (!dnsLookups.tryAcquire()) {
            throw new ServerBusyException("too many client metadata hosts are being resolved, retry later");
        }
        java.util.concurrent.CompletableFuture<InetAddress> result = new java.util.concurrent.CompletableFuture<>();
        Thread lookup;
        try {
            lookup = DNS_LOOKUPS.newThread(() -> {
                try {
                    result.complete(resolve(host));
                } catch (Throwable e) {
                    result.completeExceptionally(e);
                } finally {
                    dnsLookups.release();
                }
            });
            lookup.start();
        } catch (RuntimeException | Error e) {
            dnsLookups.release();
            throw e;
        }
        try {
            return result.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            lookup.interrupt();
            throw InvalidClientMetadataException.temporary("the host of client_id could not be resolved in time", e);
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw InvalidClientMetadataException.temporary("the host of client_id could not be resolved", e.getCause());
        } catch (InterruptedException e) {
            lookup.interrupt();
            Thread.currentThread().interrupt();
            // The caller was cancelled: says nothing about the client's document, so not remembered as its failure
            ServerBusyException cancelled = new ServerBusyException("interrupted while resolving the host of client_id");
            cancelled.initCause(e);
            throw cancelled;
        }
    }

    /** The DNS lookup itself. */
    InetAddress[] lookup(String host) throws UnknownHostException {
        return InetAddress.getAllByName(host);
    }

    /**
     * Resolves the host once. The connection then goes to this very address, so the host cannot answer the check
     * with a public address and the connection with a private one (DNS rebinding).
     */
    private InetAddress resolve(String host) {
        String bare = bareHost(host);
        InetAddress[] addresses;
        try {
            addresses = lookup(bare);
        } catch (UnknownHostException e) {
            // Temporary on purpose: Java cannot tell a deleted domain from a DNS server that failed, and refusing
            // the stored client on a DNS hiccup would sign every user of that assistant out. A lapsed domain keeps
            // its stored client until the fallback ends (see McpRegisteredClientRepository).
            throw InvalidClientMetadataException.temporary("the host of client_id could not be resolved", e);
        }
        if (!properties.isAllowInsecure()) {
            for (InetAddress address : addresses) {
                if (!isPublic(address)) {
                    throw new InvalidClientMetadataException("the host of client_id resolves to an address that is not public");
                }
            }
        }
        return addresses[0];
    }

    /**
     * A GET of {@code uri} over HTTP/1.1 on a connection to {@code address}: TLS checks the certificate against the
     * host of {@code uri}, not the address. No proxy, no redirect, and the whole exchange ends at the timeout.
     */
    byte[] get(URI uri, InetAddress address) {
        return get(uri, address, properties.getTimeout());
    }

    private byte[] get(URI uri, InetAddress address, Duration remaining) {
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        String host = bareHost(uri.getHost());
        int port = uri.getPort() != -1 ? uri.getPort() : https ? 443 : 80;
        int timeout = (int) Math.max(1, remaining.toMillis());
        Socket raw = new Socket(Proxy.NO_PROXY);
        // Socket timeouts bound each read; the watchdog bounds the whole exchange, so a server that trickles its
        // answer cannot hold this thread.
        ScheduledFuture<?> deadline = WATCHDOG.schedule(() -> closeQuietly(raw), timeout, TimeUnit.MILLISECONDS);
        try {
            raw.connect(new InetSocketAddress(address, port), timeout);
            raw.setSoTimeout(timeout);
            Socket socket = raw;
            if (https) {
                SSLSocket ssl = (SSLSocket) sslSocketFactory.createSocket(raw, host, port, true);
                SSLParameters parameters = ssl.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                if (!isIpLiteral(host)) {
                    parameters.setServerNames(List.of(new SNIHostName(host)));
                }
                ssl.setSSLParameters(parameters);
                ssl.startHandshake();
                socket = ssl;
            }
            String path = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            String hostHeader = (host.contains(":") ? "[" + host + "]" : host) + (uri.getPort() == -1 ? "" : ":" + port);
            String request =
                "GET " +
                path +
                " HTTP/1.1\r\nHost: " +
                hostHeader +
                "\r\nAccept: application/json\r\nAccept-Encoding: identity\r\nUser-Agent: JHipster-Online\r\nConnection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String statusLine = readLine(in);
            // Bytes as sent: each line with its CRLF, the status line included
            int headerBytes = statusLine.length() + 2;
            String[] status = statusLine.split(" ", 3);
            if (status.length < 2 || !status[0].startsWith("HTTP/1.")) {
                throw new InvalidClientMetadataException("the client metadata server did not answer in HTTP/1.1");
            }
            Map<String, String> headers = new HashMap<>();
            for (String line = readLine(in); ; line = readLine(in)) {
                headerBytes += line.length() + 2;
                if (headerBytes > MAX_HEADER_BYTES) {
                    throw new InvalidClientMetadataException("the client metadata server sent too many headers");
                }
                if (line.isEmpty()) {
                    break;
                }
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).strip().toLowerCase(Locale.ROOT), line.substring(colon + 1).strip());
                }
            }
            if (!"200".equals(status[1])) {
                String message = "the client metadata document returned HTTP " + status[1];
                if (isTemporaryStatus(status[1])) {
                    throw InvalidClientMetadataException.temporary(message, null);
                }
                throw new InvalidClientMetadataException(message);
            }
            byte[] bytes = headers.getOrDefault("transfer-encoding", "").toLowerCase(Locale.ROOT).contains("chunked")
                ? readChunked(in)
                : readBody(in, headers.get("content-length"));
            if (deadline.isDone()) {
                throw InvalidClientMetadataException.temporary("the client metadata document took too long to download", null);
            }
            return bytes;
        } catch (SSLHandshakeException e) {
            if (deadline.isDone()) {
                throw InvalidClientMetadataException.temporary("the client metadata document took too long to download", e);
            }
            // A certificate that does not match the host, or that nobody trusts, is a refusal: the domain may now
            // belong to someone else.
            throw new InvalidClientMetadataException("the certificate of the client metadata server was refused", e);
        } catch (IOException e) {
            if (deadline.isDone()) {
                throw InvalidClientMetadataException.temporary("the client metadata document took too long to download", e);
            }
            throw InvalidClientMetadataException.temporary("the client metadata document could not be fetched", e);
        } finally {
            deadline.cancel(false);
            closeQuietly(raw);
        }
    }

    /**
     * Whether an HTTP status says to try again later rather than that the document is refused: a server error, a
     * request timeout (408), too early (425) or too many requests (429), which a CDN in front of the host can send.
     */
    static boolean isTemporaryStatus(String status) {
        return status.startsWith("5") || "408".equals(status) || "425".equals(status) || "429".equals(status);
    }

    private byte[] readBody(InputStream in, String contentLength) throws IOException {
        if (contentLength != null) {
            long length;
            try {
                length = Long.parseLong(contentLength);
            } catch (NumberFormatException e) {
                throw new InvalidClientMetadataException("the client metadata server sent an invalid Content-Length");
            }
            if (length < 0) {
                throw new InvalidClientMetadataException("the client metadata server sent an invalid Content-Length");
            }
            if (length > properties.getMaxBytes()) {
                throw tooLarge();
            }
            byte[] bytes = in.readNBytes((int) length);
            if (bytes.length != length) {
                throw new IOException("the connection closed before the end of the document");
            }
            return bytes;
        }
        byte[] bytes = in.readNBytes(properties.getMaxBytes() + 1);
        if (bytes.length > properties.getMaxBytes()) {
            throw tooLarge();
        }
        return bytes;
    }

    /** The most trailer lines a chunked response may end with. */
    private static final int MAX_TRAILER_LINES = 32;

    private byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            int semicolon = sizeLine.indexOf(';');
            long size;
            try {
                size = Long.parseLong((semicolon >= 0 ? sizeLine.substring(0, semicolon) : sizeLine).strip(), 16);
            } catch (NumberFormatException e) {
                throw new InvalidClientMetadataException("the client metadata server sent an invalid chunk");
            }
            if (size == 0) {
                // The trailer section, through the empty line that ends the message: a connection closed before it
                // may have cut the response short
                for (int trailers = 0; !readLine(in).isEmpty(); trailers++) {
                    if (trailers >= MAX_TRAILER_LINES) {
                        throw new InvalidClientMetadataException("the client metadata server sent too many trailer lines");
                    }
                }
                return body.toByteArray();
            }
            if (size < 0 || size > properties.getMaxBytes() - body.size()) {
                throw tooLarge();
            }
            byte[] chunk = in.readNBytes((int) size);
            if (chunk.length != size) {
                throw new IOException("the connection closed in the middle of a chunk");
            }
            body.write(chunk);
            if (!readLine(in).isEmpty()) {
                throw new InvalidClientMetadataException("the client metadata server sent an invalid chunk");
            }
        }
    }

    private InvalidClientMetadataException tooLarge() {
        return new InvalidClientMetadataException("the client metadata document is larger than " + properties.getMaxBytes() + " bytes");
    }

    /** One CRLF- or LF-terminated line in ISO-8859-1, at most {@value #MAX_HEADER_BYTES} bytes. */
    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        while (true) {
            int b = in.read();
            if (b == -1) {
                throw new IOException("the connection closed in the middle of the headers");
            }
            if (b == '\n') {
                int end = line.length();
                if (end > 0 && line.charAt(end - 1) == '\r') {
                    line.setLength(end - 1);
                }
                return line.toString();
            }
            line.append((char) b);
            if (line.length() > MAX_HEADER_BYTES) {
                throw new InvalidClientMetadataException("the client metadata server sent a line that is too long");
            }
        }
    }

    private static String bareHost(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static boolean isIpLiteral(String host) {
        return host.contains(":") || host.matches("[0-9.]+");
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // closing is best effort
        }
    }

    RegisteredClient toRegisteredClient(String clientId, String id, byte[] body) {
        JsonNode document;
        try {
            document = jsonMapper.readTree(body);
        } catch (RuntimeException e) {
            throw new InvalidClientMetadataException("the client metadata document is not valid JSON", e);
        }
        if (document == null || !document.isObject()) {
            throw new InvalidClientMetadataException("the client metadata document is not a JSON object");
        }
        if (!clientId.equals(text(document, "client_id"))) {
            throw new InvalidClientMetadataException("client_id in the client metadata document does not match its URL");
        }
        if (document.has("client_secret") || document.has("client_secret_expires_at")) {
            throw new InvalidClientMetadataException("a client metadata document must not contain a client secret");
        }
        String authenticationMethod = text(document, "token_endpoint_auth_method");
        if (authenticationMethod != null && !ClientAuthenticationMethod.NONE.getValue().equals(authenticationMethod)) {
            throw new InvalidClientMetadataException("token_endpoint_auth_method must be none");
        }
        List<String> redirectUris = strings(document, "redirect_uris");
        // Without a name, the host stands for it: checked like a name, as it is stored like one
        String clientName = text(document, "client_name");
        if (clientName == null) {
            clientName = URI.create(clientId).getHost();
        }
        String error = McpClientPolicy.checkMetadata(
            redirectUris,
            authenticationMethod,
            strings(document, "grant_types"),
            strings(document, "response_types"),
            clientName
        );
        if (error != null) {
            throw new InvalidClientMetadataException(error);
        }
        RegisteredClient.Builder builder = RegisteredClient.withId(id)
            .clientId(clientId)
            .clientIdIssuedAt(Instant.now())
            .clientName(clientName)
            .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUris(uris -> uris.addAll(redirectUris));
        String scope = text(document, "scope");
        if (scope != null) {
            for (String s : scope.split(" ")) {
                if (!s.isBlank()) {
                    builder.scope(s);
                }
            }
        }
        return builder.build();
    }

    private URI checkUrl(String clientId) {
        if (!isMetadataUrl(clientId)) {
            throw new InvalidClientMetadataException("client_id is not an HTTPS URL");
        }
        URI uri;
        try {
            uri = new URI(clientId);
        } catch (URISyntaxException e) {
            throw new InvalidClientMetadataException("client_id is not a valid URL", e);
        }
        if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new InvalidClientMetadataException("client_id must be a URL with a host, without user info or fragment");
        }
        if (uri.getHost().endsWith(".")) {
            throw new InvalidClientMetadataException("the host of client_id must not end with a dot");
        }
        if (uri.getRawPath() == null || uri.getRawPath().isEmpty() || uri.getRawPath().equals("/")) {
            throw new InvalidClientMetadataException("client_id must be a URL with a path");
        }
        return uri;
    }

    static boolean isPublic(InetAddress address) {
        if (
            address.isAnyLocalAddress() ||
            address.isLoopbackAddress() ||
            address.isLinkLocalAddress() ||
            address.isSiteLocalAddress() ||
            address.isMulticastAddress()
        ) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            // 0.0.0.0/8, 100.64.0.0/10 (carrier-grade NAT), 192.0.0.0/24, 198.18.0.0/15 (benchmarks), 240.0.0.0/4
            return !(
                first == 0 ||
                (first == 100 && second >= 64 && second <= 127) ||
                (first == 192 && second == 0 && (bytes[2] & 0xff) == 0) ||
                (first == 198 && (second == 18 || second == 19)) ||
                first >= 240
            );
        }
        // IPv6 unique local addresses fc00::/7
        if ((bytes[0] & 0xfe) == 0xfc) {
            return false;
        }
        // Addresses that embed an IPv4 address: IPv4-compatible ::/96, NAT64 64:ff9b::/96 and 64:ff9b:1::/48, 6to4
        // 2002::/16, Teredo 2001::/32. Refused rather than decoded.
        boolean firstTwelveZero = true;
        for (int i = 0; i < 12; i++) {
            firstTwelveZero &= bytes[i] == 0;
        }
        int first16 = ((bytes[0] & 0xff) << 8) | (bytes[1] & 0xff);
        int second16 = ((bytes[2] & 0xff) << 8) | (bytes[3] & 0xff);
        return !(firstTwelveZero || (first16 == 0x64 && second16 == 0xff9b) || first16 == 0x2002 || (first16 == 0x2001 && second16 == 0));
    }

    /** A string member, or null when absent (or JSON null). A member present with another type is refused. */
    private static String text(JsonNode document, String name) {
        JsonNode node = document.get(name);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            throw new InvalidClientMetadataException(name + " must be a string");
        }
        return node.asString();
    }

    /** An array of strings, or null when absent (or JSON null). A member present with another type is refused. */
    private static List<String> strings(JsonNode document, String name) {
        JsonNode node = document.get(name);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isArray()) {
            throw new InvalidClientMetadataException(name + " must be an array of strings");
        }
        List<String> values = new ArrayList<>();
        for (JsonNode value : node) {
            if (!value.isString()) {
                throw new InvalidClientMetadataException(name + " must be an array of strings");
            }
            values.add(value.asString());
        }
        return values;
    }

    /**
     * The client ID metadata document can't be used. {@link #isTemporary()} tells a failure to reach the document
     * (network error, timeout, HTTP 5xx, too many fetches at once) from a document that was refused.
     */
    public static class InvalidClientMetadataException extends RuntimeException {

        private final boolean temporary;

        public InvalidClientMetadataException(String message) {
            this(message, false);
        }

        public InvalidClientMetadataException(String message, Throwable cause) {
            super(message, cause);
            this.temporary = false;
        }

        InvalidClientMetadataException(String message, boolean temporary) {
            super(message);
            this.temporary = temporary;
        }

        private InvalidClientMetadataException(String message, Throwable cause, boolean temporary) {
            super(message, cause);
            this.temporary = temporary;
        }

        static InvalidClientMetadataException temporary(String message, Throwable cause) {
            return new InvalidClientMetadataException(message, cause, true);
        }

        public boolean isTemporary() {
            return temporary;
        }
    }

    /** This server's own load, not the client's document: temporary, and not remembered as a failure of the client. */
    /** A temporary failure that comes from this server (its load, or a cancelled request), not from the client's document. */
    static class ServerBusyException extends InvalidClientMetadataException {

        ServerBusyException(String message) {
            super(message, true);
        }
    }
}
