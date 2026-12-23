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

import io.github.jhipster.online.config.ApplicationProperties;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Keeps an in-memory index of the JHipster documentation: reads the documentation site's
 * sitemap.xml, downloads its documentation pages one at a time, and rebuilds the index on a
 * schedule. Until the first build ends, searches find nothing and say so.
 */
@Service
public class DocsSearchService {

    private static final Logger log = LoggerFactory.getLogger(DocsSearchService.class);

    private static final Pattern LOC = Pattern.compile("<loc>\\s*([^<\\s]+)\\s*</loc>", Pattern.CASE_INSENSITIVE);

    /** Pages that are not documentation: blog posts and release notes (dated paths), the marketplace, feeds and files. */
    private static final Pattern SKIPPED_PATH = Pattern.compile(
        "^/(\\d{4}/.*|modules/marketplace.*|tags?/.*|page\\d+/?.*|feed.*|news/.*)$|\\.(xml|json|pdf|png|jpe?g|gif|svg|zip|txt)$",
        Pattern.CASE_INSENSITIVE
    );

    /** Delay before the next try after a failed build. */
    static final Duration RETRY_DELAY = Duration.ofMinutes(10);

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().daemon().name("docs-index-watchdog").factory()
    );

    public record Status(boolean ready, int pages, int sections, Instant builtAt, String source) {}

    private final ApplicationProperties.Mcp.Docs properties;

    private final HttpClient httpClient;

    /** An index and when it was built (null before the first build), published together. */
    private record Built(DocsIndex index, Instant at) {}

    private volatile Built built = new Built(DocsIndex.empty(), null);

    private ScheduledExecutorService scheduler;

    public DocsSearchService(ApplicationProperties applicationProperties) {
        this.properties = applicationProperties.getMcp().getDocs();
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(properties.getTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!properties.isEnabled() || scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("docs-index").factory());
        scheduler.schedule(this::refreshAndReschedule, 0, TimeUnit.MILLISECONDS);
    }

    /** Builds the index, then plans the next build: after the refresh interval, or sooner after a failure. */
    private void refreshAndReschedule() {
        boolean built = refreshQuietly();
        Duration delay = built ? properties.getRefreshInterval() : RETRY_DELAY;
        if (!scheduler.isShutdown()) {
            scheduler.schedule(this::refreshAndReschedule, Math.max(60_000L, delay.toMillis()), TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    public Status status() {
        Built current = built;
        return new Status(current.at() != null, current.index().pages(), current.index().size(), current.at(), properties.getBaseUrl());
    }

    public List<DocsIndex.Hit> search(String query, int limit) {
        return built.index().search(query, limit);
    }

    private boolean refreshQuietly() {
        try {
            refresh();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | IOException e) {
            log.warn("Could not index the JHipster documentation from {}: {}", properties.getBaseUrl(), e.getMessage());
        }
        return false;
    }

    /** Rebuilds the index; the previous one keeps answering until the new one is complete. */
    public void refresh() throws IOException, InterruptedException {
        URI base = URI.create(properties.getBaseUrl().replaceAll("/+$", "") + "/");
        List<URI> pages = pageUris(base, fetch(base.resolve("sitemap.xml")));
        List<DocsIndex.Section> sections = new ArrayList<>();
        int indexed = 0;
        for (URI page : pages) {
            try {
                List<DocsIndex.Section> found = DocsIndex.sections(page.toString(), fetch(page));
                if (!found.isEmpty()) {
                    // A page that yields nothing (a changed layout, an error page) does not count as read.
                    sections.addAll(found);
                    indexed++;
                }
            } catch (IOException | RuntimeException e) {
                // One page that cannot be read or parsed must not stop the whole index from building
                log.debug("Skipped documentation page {}: {}", page, e.getMessage());
            }
            if (!properties.getDelay().isZero()) {
                Thread.sleep(properties.getDelay().toMillis());
            }
        }
        if (indexed == 0) {
            throw new IOException("no documentation page could be read");
        }
        // Compared with the sitemap, not with the last index: a mostly failed crawl is refused, while a site that
        // really got smaller is accepted instead of being crawled again every few minutes.
        if (indexed * 2 < pages.size()) {
            throw new IOException("only " + indexed + " of the " + pages.size() + " pages of the sitemap could be read; keeping the index");
        }
        built = new Built(new DocsIndex(sections, indexed), Instant.now());
        log.info("Indexed {} JHipster documentation pages ({} sections) from {}", indexed, sections.size(), base);
    }

    /** The sitemap's documentation pages on the documentation site's own host, at most maxPages. */
    List<URI> pageUris(URI base, String sitemap) {
        Set<URI> pages = new LinkedHashSet<>();
        Matcher loc = LOC.matcher(sitemap);
        while (loc.find() && pages.size() < properties.getMaxPages()) {
            URI uri;
            try {
                String location = loc.group(1).replace("&amp;", "&");
                // A fragment is not part of the request: /guide/#install and /guide/ are the same page to fetch
                int fragment = location.indexOf('#');
                uri = URI.create(fragment < 0 ? location : location.substring(0, fragment)).normalize();
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (
                !base.getScheme().equalsIgnoreCase(uri.getScheme()) ||
                uri.getHost() == null ||
                !uri.getHost().equalsIgnoreCase(base.getHost()) ||
                uri.getPort() != base.getPort() ||
                uri.getRawQuery() != null
            ) {
                continue;
            }
            String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
            if ("/".equals(path) || SKIPPED_PATH.matcher(path.toLowerCase(Locale.ROOT)).find()) {
                continue;
            }
            pages.add(uri);
        }
        return List.copyOf(pages);
    }

    private String fetch(URI uri) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(properties.getTimeout())
            .header("User-Agent", "JHipster-Online-docs-index")
            .GET()
            .build();
        HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        long deadlineNanos = System.nanoTime() + properties.getTimeout().toNanos();
        // The request timeout ends with the headers: close the body at the deadline so a slow page cannot stall the build.
        ScheduledFuture<?> deadline = WATCHDOG.schedule(
            () -> {
                try {
                    response.body().close();
                } catch (IOException ignored) {
                    // closing is best effort
                }
            },
            properties.getTimeout().toMillis(),
            TimeUnit.MILLISECONDS
        );
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException(uri + " answered " + response.statusCode());
            }
            byte[] bytes = body.readNBytes(properties.getMaxPageBytes() + 1);
            if (bytes.length > properties.getMaxPageBytes()) {
                throw new IOException(uri + " is larger than " + properties.getMaxPageBytes() + " bytes");
            }
            // The watchdog may still be queued past the deadline: the clock decides, the watchdog only ends a stalled read
            if (deadline.isDone() || System.nanoTime() - deadlineNanos > 0) {
                throw new IOException(uri + " took longer than " + properties.getTimeout().toSeconds() + " s to download");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } finally {
            deadline.cancel(false);
        }
    }
}
