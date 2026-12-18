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

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DocsIndexTest {

    static final String OAUTH_PAGE = """
    <!doctype html><html><head><title>Using OAuth2 and OpenID Connect</title>
    <script>var tracking = "keycloak keycloak keycloak";</script></head>
    <body><nav><a href="/">Home</a> keycloak menu</nav>
    <main>
      <h1 id="oauth2">Using OAuth2</h1>
      <p>JHipster supports OAuth 2.0 &amp; OpenID Connect.</p>
      <h2 id="keycloak">Keycloak</h2>
      <p>Keycloak is the default OpenID Connect server configured with JHipster.</p>
      <pre>docker compose -f src/main/docker/keycloak.yml up -d</pre>
      <h2>Okta</h2>
      <p>Use Okta as an alternative &#8212; set the issuer URI.</p>
    </main>
    <footer>keycloak footer</footer></body></html>
    """;

    static final String DOCKER_PAGE = """
    <html><head><title>Docker Compose</title></head><body><article>
    <h1 id="docker-compose">Docker Compose</h1><p>Run the whole stack, Keycloak included, with docker compose.</p>
    </article></body></html>
    """;

    @Test
    void splitsAPageAtItsHeadingsAndDropsNavigationAndScripts() {
        List<DocsIndex.Section> sections = DocsIndex.sections("https://docs.test/security/", OAUTH_PAGE);
        assertThat(sections).extracting(DocsIndex.Section::heading).containsExactly("Using OAuth2", "Keycloak", "Okta");
        assertThat(sections)
            .extracting(DocsIndex.Section::url)
            .containsExactly("https://docs.test/security/#oauth2", "https://docs.test/security/#keycloak", "https://docs.test/security/");
        assertThat(sections.get(0).pageTitle()).isEqualTo("Using OAuth2 and OpenID Connect");
        assertThat(sections.get(0).text()).isEqualTo("JHipster supports OAuth 2.0 & OpenID Connect.");
        assertThat(sections.get(2).text()).contains("alternative — set");
        assertThat(String.join(" ", sections.stream().map(DocsIndex.Section::text).toList())).doesNotContain("menu", "footer", "tracking");
    }

    @Test
    void ranksTheMostSpecificSectionFirst() {
        List<DocsIndex.Section> sections = new java.util.ArrayList<>(DocsIndex.sections("https://docs.test/security/", OAUTH_PAGE));
        sections.addAll(DocsIndex.sections("https://docs.test/docker-compose/", DOCKER_PAGE));
        DocsIndex index = new DocsIndex(sections, 2);
        assertThat(index.pages()).isEqualTo(2);

        List<DocsIndex.Hit> hits = index.search("Keycloak OpenID", 5);
        assertThat(hits.get(0).section().url()).isEqualTo("https://docs.test/security/#keycloak");
        assertThat(hits.get(0).snippet()).startsWith("Keycloak is the default");
        assertThat(hits)
            .extracting(hit -> hit.section().url())
            .doesNotHaveDuplicates();

        assertThat(index.search("docker compose", 1))
            .singleElement()
            .satisfies(hit -> assertThat(hit.section().pageTitle()).isEqualTo("Docker Compose"));
        assertThat(index.search("kubernetes", 5)).isEmpty();
        assertThat(index.search("  ?! ", 5)).isEmpty();
        assertThat(DocsIndex.empty().search("keycloak", 5)).isEmpty();
    }

    @Test
    void snippetsAreShortAndMarkCutText() {
        String text = "a ".repeat(400) + "needle " + "b ".repeat(400);
        String snippet = DocsIndex.snippet(text, Set.of("needle"));
        assertThat(snippet).startsWith("…").endsWith("…").contains("needle");
        assertThat(snippet.length()).isLessThan(300);
    }

    @Test
    void keepsHeadersInsideTheArticleAndOneHitPerPage() {
        String page =
            "<html><head><title>Guide</title></head><body><header>site menu</header><article><header><h1 id=\"top\">Guide</h1></header>" +
            "<p>gateway intro</p><h2 id=\"a\">Gateway A</h2><p>gateway gateway</p><h2 id=\"b\">Gateway B</h2><p>gateway</p></article></body></html>";
        List<DocsIndex.Section> sections = DocsIndex.sections("https://docs.test/guide/", page);
        assertThat(sections).extracting(DocsIndex.Section::heading).containsExactly("Guide", "Gateway A", "Gateway B");
        assertThat(String.join(" ", sections.stream().map(DocsIndex.Section::text).toList())).doesNotContain("site menu");
        assertThat(new DocsIndex(sections, 1).search("gateway", 5)).hasSize(1);
    }

    @Test
    void readsTheIdAttributeItselfAndTagsWithQuotedGreaterThanSigns() {
        String page =
            "<html><body><main><h2 data-id=\"wrong\" title=\"a > b\" id=\"right\">First</h2><p>one</p>" +
            "<h2 data-id=\"only\">Second</h2><p>two</p></main></body></html>";
        List<DocsIndex.Section> sections = DocsIndex.sections("https://docs.test/p/", page);
        assertThat(sections).extracting(DocsIndex.Section::heading).containsExactly("First", "Second");
        assertThat(sections).extracting(DocsIndex.Section::url).containsExactly("https://docs.test/p/#right", "https://docs.test/p/");
    }

    @Test
    void aMainTagInAScriptOrACommentDoesNotHideTheArticle() {
        String page =
            "<html><head><script>var t = '<main>';</script></head><body><!-- <main> --><nav>menu</nav>" +
            "<article><h1>Title</h1><p>body text</p></article></body></html>";
        List<DocsIndex.Section> sections = DocsIndex.sections("https://docs.test/p/", page);
        assertThat(sections).extracting(DocsIndex.Section::heading).containsExactly("Title");
        assertThat(sections.get(0).text()).isEqualTo("body text");
    }

    @Test
    void hostileMarkupIsReadInLinearTime() {
        int size = 1024 * 1024;
        for (String unit : List.of(
            "<",
            "<!--",
            "<h1>",
            "<body>",
            "<main>",
            "<script>",
            "<a id=\"",
            "&#1111",
            "<a \">",
            "<a '\">",
            "<h2 id='>"
        )) {
            String page = unit.repeat(size / unit.length());
            long start = System.nanoTime();
            DocsIndex.sections("https://docs.test/x", page);
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertThat(millis).as(unit).isLessThan(3000);
        }
    }

    @Test
    void aMainInsideATemplateDoesNotHideTheArticle() {
        String page =
            "<html><body><template><main>Preview</main></template><article><h1>Setup</h1><p>Setup guide</p></article></body></html>";
        List<DocsIndex.Section> sections = DocsIndex.sections("https://docs.test/p/", page);
        assertThat(sections).extracting(DocsIndex.Section::text).containsExactly("Setup guide");
    }

    @Test
    void aVisibleMainStillWinsOverAnArticle() {
        String page = "<html><body><article><p>teaser</p></article><main><h1>Real</h1><p>content</p></main></body></html>";
        assertThat(DocsIndex.sections("https://docs.test/p/", page)).extracting(DocsIndex.Section::text).containsExactly("content");
    }

    @Test
    void aSnippetShowsAWordThatLowerCasingSplits() {
        String text = "x ".repeat(400) + "Contributed by İsmail to the guide.";
        Set<String> terms = new java.util.LinkedHashSet<>(DocsIndex.tokens("İsmail"));
        assertThat(DocsIndex.snippet(text, terms)).contains("İsmail");
    }

    @Test
    void aLongPageTitleIsIndexedOnlyUpToTheCap() {
        String title = java.util.stream.IntStream.range(0, 500)
            .mapToObj(n -> "word" + n)
            .collect(java.util.stream.Collectors.joining(" "));
        DocsIndex index = new DocsIndex(List.of(new DocsIndex.Section(title, "", "https://docs.test/p/", "body")), 1);
        assertThat(index.search("word0", 1)).hasSize(1);
        assertThat(index.search("word" + (DocsIndex.MAX_HEADING_TERMS / 2 - 1), 1)).hasSize(1);
        assertThat(index.search("word" + DocsIndex.MAX_HEADING_TERMS / 2, 1)).isEmpty();
    }

    @Test
    void manyTagsAfterAQuoteThatNeverClosesAreReadInLinearTime() {
        // Each tag holds a closed quote, then a '>' that ends it, and a later stray quote never closes
        String page = "<a b=\"c\" d>x".repeat(60_000) + "<a \"" + "<p>y</p>".repeat(60_000);
        long start = System.nanoTime();
        DocsIndex.sections("https://docs.test/x", "<a x=\"" + page);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(3000);
    }

    @Test
    void aLongTitleIsTokenizedOncePerPage() {
        String title = "word ".repeat(20_000);
        List<DocsIndex.Section> sections = java.util.stream.IntStream.range(0, 5_000)
            .mapToObj(n -> new DocsIndex.Section(title, "heading " + n, "https://docs.test/p/#h" + n, "body"))
            .toList();
        long start = System.nanoTime();
        DocsIndex index = new DocsIndex(sections, 1);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(3000);
        assertThat(index.search("heading 42", 1))
            .extracting(hit -> hit.section().url())
            .containsExactly("https://docs.test/p/#h42");
    }

    @Test
    void cutsNeverSplitASurrogatePair() {
        String emoji = "\uD83D\uDE00";
        String end = DocsIndex.snippet("a".repeat(279) + emoji + " tail", Set.of("zzz"));
        assertThat(end).doesNotContain("\uD83D…").endsWith("…");
        String start = DocsIndex.snippet("b".repeat(10) + emoji + "c".repeat(91) + " needle " + "d".repeat(400), Set.of("needle"));
        assertThat(Character.isLowSurrogate(start.charAt(1))).isFalse();
        for (String text : List.of(end, start)) {
            for (int k = 0; k < text.length(); k++) {
                char c = text.charAt(k);
                if (Character.isHighSurrogate(c)) {
                    assertThat(k + 1 < text.length() && Character.isLowSurrogate(text.charAt(k + 1)))
                        .as(text)
                        .isTrue();
                }
                if (Character.isLowSurrogate(c)) {
                    assertThat(k > 0 && Character.isHighSurrogate(text.charAt(k - 1)))
                        .as(text)
                        .isTrue();
                }
            }
        }
        String page = "<html><body><main><h1>T</h1><p>" + "e".repeat(DocsIndex.MAX_SECTION_CHARS - 1) + emoji + "</p></main></body></html>";
        String text = DocsIndex.sections("https://docs.test/p/", page).get(0).text();
        assertThat(Character.isHighSurrogate(text.charAt(text.length() - 1))).isFalse();
    }
}
