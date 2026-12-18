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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.jhipster.online.config.ApplicationProperties;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DocsSearchServiceTest {

    private HttpServer server;

    private final Map<String, String> pages = new ConcurrentHashMap<>();

    private final List<String> requested = new java.util.concurrent.CopyOnWriteArrayList<>();

    private String base;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requested.add(path);
            String body = pages.get(path);
            byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private DocsSearchService service(int maxPageBytes) {
        ApplicationProperties properties = new ApplicationProperties();
        ApplicationProperties.Mcp.Docs docs = properties.getMcp().getDocs();
        docs.setBaseUrl(base + "/");
        docs.setDelay(Duration.ZERO);
        docs.setMaxPageBytes(maxPageBytes);
        return new DocsSearchService(properties);
    }

    @Test
    void indexesTheSitemapsDocumentationPagesOnly() throws Exception {
        pages.put(
            "/sitemap.xml",
            "<urlset>" +
                loc(base + "/") +
                loc(base + "/security/") +
                loc(base + "/docker-compose/") +
                loc(base + "/missing/") +
                loc(base + "/2025/01/01/jhipster-release-9.0.0.html") +
                loc(base + "/modules/marketplace/details/x") +
                loc("https://elsewhere.test/security/") +
                loc(base + "/security/?q=1") +
                "</urlset>"
        );
        pages.put("/security/", DocsIndexTest.OAUTH_PAGE);
        pages.put("/docker-compose/", DocsIndexTest.DOCKER_PAGE);
        pages.put("/2025/01/01/jhipster-release-9.0.0.html", "<title>Release</title><p>keycloak</p>");

        DocsSearchService service = service(1024 * 1024);
        assertThat(service.status().ready()).isFalse();
        assertThat(service.search("keycloak", 5)).isEmpty();

        service.refresh();

        assertThat(requested).containsExactly("/sitemap.xml", "/security/", "/docker-compose/", "/missing/");
        DocsSearchService.Status status = service.status();
        assertThat(status.ready()).isTrue();
        assertThat(status.pages()).isEqualTo(2);
        assertThat(service.search("keycloak", 5).get(0).section().url()).isEqualTo(base + "/security/#keycloak");
    }

    @Test
    void skipsPagesOverTheSizeLimitAndFailsWhenNothingIsLeft() {
        pages.put("/sitemap.xml", "<urlset>" + loc(base + "/security/") + "</urlset>");
        pages.put("/security/", DocsIndexTest.OAUTH_PAGE);
        DocsSearchService service = service(100);
        // The sitemap itself fits; the page does not.
        assertThatThrownBy(service::refresh).hasMessageContaining("no documentation page");
        assertThat(service.status().ready()).isFalse();
    }

    @Test
    void pageUrisKeepTheBaseHostAndCapTheCount() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getMcp().getDocs().setMaxPages(2);
        DocsSearchService service = new DocsSearchService(properties);
        URI site = URI.create("https://www.jhipster.tech/");
        String sitemap =
            loc("https://www.jhipster.tech/creating-an-app/") +
            loc("http://www.jhipster.tech/insecure/") +
            loc("https://www.jhipster.tech/jdl/intro") +
            loc("https://www.jhipster.tech/kubernetes/") +
            loc("not a uri");
        assertThat(service.pageUris(site, sitemap)).containsExactly(
            URI.create("https://www.jhipster.tech/creating-an-app/"),
            URI.create("https://www.jhipster.tech/jdl/intro")
        );
    }

    @Test
    void pageUrisCountAPageOnceWhateverItsFragments() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getMcp().getDocs().setMaxPages(2);
        DocsSearchService service = new DocsSearchService(properties);
        URI site = URI.create("https://www.jhipster.tech/");
        String sitemap =
            loc("https://www.jhipster.tech/guide/#install") +
            loc("https://www.jhipster.tech/guide/#upgrade") +
            loc("https://www.jhipster.tech/reference/");
        assertThat(service.pageUris(site, sitemap)).containsExactly(
            URI.create("https://www.jhipster.tech/guide/"),
            URI.create("https://www.jhipster.tech/reference/")
        );
    }

    private static String loc(String url) {
        return "<url><loc>" + url + "</loc></url>";
    }

    @Test
    void aMostlyFailedRebuildKeepsThePreviousIndex() throws Exception {
        pages.put("/sitemap.xml", "<urlset>" + loc(base + "/a/") + loc(base + "/b/") + loc(base + "/c/") + "</urlset>");
        pages.put("/a/", DocsIndexTest.OAUTH_PAGE);
        pages.put("/b/", DocsIndexTest.DOCKER_PAGE);
        pages.put("/c/", DocsIndexTest.DOCKER_PAGE);
        DocsSearchService service = service(1024 * 1024);
        service.refresh();
        assertThat(service.status().pages()).isEqualTo(3);
        pages.remove("/a/");
        pages.remove("/b/");
        assertThatThrownBy(service::refresh).hasMessageContaining("keeping the index");
        assertThat(service.status().pages()).isEqualTo(3);
        assertThat(service.search("keycloak", 5)).isNotEmpty();
    }

    @Test
    void pagesWithoutSectionsDoNotReplaceTheIndex() throws Exception {
        pages.put("/sitemap.xml", "<urlset>" + loc(base + "/a/") + loc(base + "/b/") + "</urlset>");
        pages.put("/a/", DocsIndexTest.OAUTH_PAGE);
        pages.put("/b/", DocsIndexTest.DOCKER_PAGE);
        DocsSearchService service = service(1024 * 1024);
        service.refresh();
        assertThat(service.status().pages()).isEqualTo(2);
        // A changed layout: every page answers, but none yields a section
        pages.put("/a/", "<html><body></body></html>");
        pages.put("/b/", "<html><body></body></html>");
        assertThatThrownBy(service::refresh).hasMessageContaining("no documentation page could be read");
        assertThat(service.status().pages()).isEqualTo(2);
        assertThat(service.search("keycloak", 5)).isNotEmpty();
    }

    @Test
    void aSiteThatReallyGotSmallerIsAccepted() throws Exception {
        pages.put("/sitemap.xml", "<urlset>" + loc(base + "/a/") + loc(base + "/b/") + loc(base + "/c/") + "</urlset>");
        pages.put("/a/", DocsIndexTest.OAUTH_PAGE);
        pages.put("/b/", DocsIndexTest.DOCKER_PAGE);
        pages.put("/c/", DocsIndexTest.DOCKER_PAGE);
        DocsSearchService service = service(1024 * 1024);
        service.refresh();
        assertThat(service.status().pages()).isEqualTo(3);

        // The site drops two pages, and so does its sitemap: the smaller index replaces the old one
        pages.put("/sitemap.xml", "<urlset>" + loc(base + "/a/") + "</urlset>");
        service.refresh();
        assertThat(service.status().pages()).isEqualTo(1);
    }

    @Test
    void aPageThatCannotBeParsedDoesNotStopTheIndex() throws Exception {
        pages.put("/sitemap.xml", "<urlset>" + loc(base + "/a/") + loc(base + "/b/") + "</urlset>");
        pages.put("/a/", "<title>Team</title><h2 id=\"team\">Team</h2><p>İsmail İnce maintains keycloak support</p>");
        pages.put("/b/", DocsIndexTest.DOCKER_PAGE);
        DocsSearchService service = service(1024 * 1024);
        service.refresh();
        assertThat(service.status().pages()).isEqualTo(2);
        assertThat(service.search("keycloak", 5)).isNotEmpty();
    }
}
