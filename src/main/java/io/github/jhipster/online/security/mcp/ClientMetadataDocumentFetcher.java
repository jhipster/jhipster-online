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
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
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
 * time, and a short memory of failures. Known gap: the host is resolved for the check and again for the connection, so
 * a DNS server that changes its answer in between (DNS rebinding) could still reach a private address.
 */
public class ClientMetadataDocumentFetcher {

    public static final int MAX_CLIENT_ID_LENGTH = 512;

    private final ApplicationProperties.Mcp.ClientMetadata properties;

    private final HttpClient httpClient;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "client-metadata-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    /** At most this many documents are downloaded at once, so unauthenticated requests cannot take every thread. */
    static final int MAX_CONCURRENT_FETCHES = 4;

    private final Semaphore concurrentFetches = new Semaphore(MAX_CONCURRENT_FETCHES);

    /** A document that failed is not fetched again for a minute. */
    private final Cache<String, String> recentFailures = CacheBuilder.newBuilder()
        .maximumSize(10_000)
        .expireAfterWrite(Duration.ofMinutes(1))
        .build();

    public ClientMetadataDocumentFetcher(ApplicationProperties.Mcp.ClientMetadata properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(properties.getTimeout())
            .build();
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
        String recentFailure = recentFailures.getIfPresent(clientId);
        if (recentFailure != null) {
            throw new InvalidClientMetadataException(recentFailure);
        }
        try {
            return toRegisteredClient(clientId, id, download(clientId));
        } catch (InvalidClientMetadataException e) {
            recentFailures.put(clientId, e.getMessage());
            throw e;
        }
    }

    private byte[] download(String clientId) {
        URI uri = checkUrl(clientId);
        if (!concurrentFetches.tryAcquire()) {
            throw new InvalidClientMetadataException("too many client metadata documents are being fetched, retry later");
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(properties.getTimeout())
            .header("Accept", "application/json")
            .GET()
            .build();
        InputStream[] body = new InputStream[1];
        // The request timeout only covers the response headers: close the body at the deadline so a server that
        // sends it slowly cannot hold this thread.
        ScheduledFuture<?> deadline = WATCHDOG.schedule(
            () -> {
                InputStream in;
                synchronized (body) {
                    in = body[0];
                }
                if (in != null) {
                    try {
                        in.close();
                    } catch (IOException ignored) {
                        // closing is best effort
                    }
                }
            },
            properties.getTimeout().toMillis(),
            TimeUnit.MILLISECONDS
        );
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            synchronized (body) {
                body[0] = response.body();
            }
            if (deadline.isDone()) {
                response.body().close();
                throw new InvalidClientMetadataException("the client metadata document took too long to download");
            }
            try (InputStream in = response.body()) {
                if (response.statusCode() != 200) {
                    throw new InvalidClientMetadataException("the client metadata document returned HTTP " + response.statusCode());
                }
                byte[] bytes = in.readNBytes(properties.getMaxBytes() + 1);
                if (deadline.isDone()) {
                    throw new InvalidClientMetadataException("the client metadata document took too long to download");
                }
                if (bytes.length > properties.getMaxBytes()) {
                    throw new InvalidClientMetadataException(
                        "the client metadata document is larger than " + properties.getMaxBytes() + " bytes"
                    );
                }
                return bytes;
            }
        } catch (IOException e) {
            throw new InvalidClientMetadataException("the client metadata document could not be fetched", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InvalidClientMetadataException("the client metadata document could not be fetched", e);
        } finally {
            deadline.cancel(false);
            concurrentFetches.release();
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
        String clientName = text(document, "client_name");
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
            .clientName(clientName != null ? clientName : URI.create(clientId).getHost())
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
        if (uri.getRawPath() == null || uri.getRawPath().isEmpty() || uri.getRawPath().equals("/")) {
            throw new InvalidClientMetadataException("client_id must be a URL with a path");
        }
        if (!properties.isAllowInsecure()) {
            checkPublicHost(uri.getHost());
        }
        return uri;
    }

    private static void checkPublicHost(String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new InvalidClientMetadataException("the host of client_id could not be resolved", e);
        }
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw new InvalidClientMetadataException("the host of client_id resolves to an address that is not public");
            }
        }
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

    private static String text(JsonNode document, String name) {
        JsonNode node = document.get(name);
        return node != null && node.isString() ? node.asString() : null;
    }

    private static List<String> strings(JsonNode document, String name) {
        JsonNode node = document.get(name);
        if (node == null || !node.isArray()) {
            return null;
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

    /** The client ID metadata document can't be used. */
    public static class InvalidClientMetadataException extends RuntimeException {

        public InvalidClientMetadataException(String message) {
            super(message);
        }

        public InvalidClientMetadataException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
