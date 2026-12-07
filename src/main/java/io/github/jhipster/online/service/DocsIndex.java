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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An immutable full-text index of documentation pages, split into sections at their h1 to h3
 * headings and ranked with BM25 (headings and page titles weigh more than body text).
 */
public final class DocsIndex {

    public record Section(String pageTitle, String heading, String url, String text) {}

    public record Hit(Section section, double score, String snippet) {}

    private static final Pattern DROPPED_ELEMENTS = Pattern.compile(
        "<(script|style|nav|header|footer|aside|svg|noscript|form|button)\\b[^>]*>.*?</\\1\\s*>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private static final Pattern COMMENTS = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

    private static final Pattern TITLE = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern MAIN = Pattern.compile(
        "<(main|article)\\b[^>]*>(.*)</\\1\\s*>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private static final Pattern BODY = Pattern.compile("<body\\b[^>]*>(.*)</body\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern HEADING = Pattern.compile(
        "<h([1-3])\\b([^>]*)>(.*?)</h\\1\\s*>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private static final Pattern ID_ATTRIBUTE = Pattern.compile("\\bid\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern BLOCK_TAGS = Pattern.compile(
        "</?(p|div|li|ul|ol|tr|td|th|table|pre|br|h[1-6]|blockquote|section|dt|dd)\\b[^>]*>",
        Pattern.CASE_INSENSITIVE
    );

    private static final Pattern TAGS = Pattern.compile("<[^>]+>");

    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x?)([0-9a-fA-F]+);");

    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\r]+");

    private static final Pattern BLANK_LINES = Pattern.compile("\\n\\s*\\n+");

    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}]+");

    /** Characters of a section's text kept in memory; enough to rank and quote it. */
    static final int MAX_SECTION_CHARS = 8000;

    private static final int SNIPPET_CHARS = 280;

    private static final double K1 = 1.2;

    private static final double B = 0.75;

    private static final int HEADING_WEIGHT = 3;

    private final List<Section> sections;

    private final List<Map<String, Integer>> termFrequencies;

    private final int[] lengths;

    private final Map<String, Integer> documentFrequencies;

    private final double averageLength;

    private final int pages;

    public DocsIndex(List<Section> sections, int pages) {
        this.sections = List.copyOf(sections);
        this.pages = pages;
        this.termFrequencies = new ArrayList<>(sections.size());
        this.lengths = new int[sections.size()];
        this.documentFrequencies = new HashMap<>();
        long total = 0;
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            Map<String, Integer> frequencies = new HashMap<>();
            int length = 0;
            for (String token : tokens(section.pageTitle() + " " + section.heading())) {
                frequencies.merge(token, HEADING_WEIGHT, Integer::sum);
                length += HEADING_WEIGHT;
            }
            for (String token : tokens(section.text())) {
                frequencies.merge(token, 1, Integer::sum);
                length++;
            }
            frequencies.keySet().forEach(term -> documentFrequencies.merge(term, 1, Integer::sum));
            termFrequencies.add(frequencies);
            lengths[i] = length;
            total += length;
        }
        this.averageLength = sections.isEmpty() ? 1 : Math.max(1, (double) total / sections.size());
    }

    public static DocsIndex empty() {
        return new DocsIndex(List.of(), 0);
    }

    public int pages() {
        return pages;
    }

    public int size() {
        return sections.size();
    }

    public List<Hit> search(String query, int limit) {
        Set<String> terms = new LinkedHashSet<>(tokens(query));
        if (terms.isEmpty() || sections.isEmpty()) {
            return List.of();
        }
        List<Hit> hits = new ArrayList<>();
        int n = sections.size();
        for (int i = 0; i < n; i++) {
            Map<String, Integer> frequencies = termFrequencies.get(i);
            double score = 0;
            int matched = 0;
            for (String term : terms) {
                Integer tf = frequencies.get(term);
                if (tf == null) {
                    continue;
                }
                matched++;
                int df = documentFrequencies.get(term);
                double idf = Math.log(1 + (n - df + 0.5) / (df + 0.5));
                score += (idf * tf * (K1 + 1)) / (tf + K1 * (1 - B + (B * lengths[i]) / averageLength));
            }
            if (matched > 0) {
                // Sections that hold every term come first.
                score *= (double) matched / terms.size();
                hits.add(new Hit(sections.get(i), score, null));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        List<Hit> top = new ArrayList<>();
        Set<String> urls = new LinkedHashSet<>();
        for (Hit hit : hits) {
            if (top.size() >= limit) {
                break;
            }
            if (urls.add(hit.section().url())) {
                top.add(new Hit(hit.section(), hit.score(), snippet(hit.section().text(), terms)));
            }
        }
        return top;
    }

    /** Splits a documentation page into sections at its h1 to h3 headings. */
    public static List<Section> sections(String url, String html) {
        String withoutComments = COMMENTS.matcher(html).replaceAll(" ");
        Matcher titleMatcher = TITLE.matcher(withoutComments);
        String pageTitle = titleMatcher.find() ? text(titleMatcher.group(1)).strip() : url;
        String content = DROPPED_ELEMENTS.matcher(withoutComments).replaceAll(" ");
        Matcher main = MAIN.matcher(content);
        if (main.find()) {
            content = main.group(2);
        } else {
            Matcher body = BODY.matcher(content);
            if (body.find()) {
                content = body.group(1);
            }
        }
        String base = url.contains("#") ? url.substring(0, url.indexOf('#')) : url;
        List<Section> sections = new ArrayList<>();
        Matcher heading = HEADING.matcher(content);
        int start = 0;
        String currentHeading = "";
        String currentUrl = base;
        while (heading.find()) {
            add(sections, pageTitle, currentHeading, currentUrl, content.substring(start, heading.start()));
            currentHeading = text(heading.group(3)).strip();
            Matcher id = ID_ATTRIBUTE.matcher(heading.group(2));
            currentUrl = id.find() ? base + "#" + id.group(1) : base;
            start = heading.end();
        }
        add(sections, pageTitle, currentHeading, currentUrl, content.substring(start));
        return sections;
    }

    private static void add(List<Section> sections, String pageTitle, String heading, String url, String html) {
        String text = text(html).strip();
        if (text.isEmpty() && heading.isEmpty()) {
            return;
        }
        if (text.length() > MAX_SECTION_CHARS) {
            text = text.substring(0, MAX_SECTION_CHARS);
        }
        sections.add(new Section(pageTitle, heading, url, text));
    }

    /** The visible text of an HTML fragment, one line per block. */
    static String text(String html) {
        String text = BLOCK_TAGS.matcher(html).replaceAll("\n");
        text = TAGS.matcher(text).replaceAll("");
        text = decode(text);
        text = SPACES.matcher(text).replaceAll(" ");
        return BLANK_LINES.matcher(text).replaceAll("\n");
    }

    private static String decode(String text) {
        Matcher numeric = NUMERIC_ENTITY.matcher(text);
        StringBuilder out = new StringBuilder();
        while (numeric.find()) {
            String replacement;
            try {
                int code = Integer.parseInt(numeric.group(2), numeric.group(1).isEmpty() ? 10 : 16);
                replacement = Character.isValidCodePoint(code) ? new String(Character.toChars(code)) : " ";
            } catch (NumberFormatException e) {
                replacement = " ";
            }
            numeric.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        numeric.appendTail(out);
        return out
            .toString()
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&");
    }

    static List<String> tokens(String text) {
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String token = matcher.group();
            if (token.length() > 1 || Character.isDigit(token.charAt(0))) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    /** About {@value #SNIPPET_CHARS} characters around the first query term in the text. */
    static String snippet(String text, Set<String> terms) {
        String flat = text.replace('\n', ' ');
        String lower = flat.toLowerCase(Locale.ROOT);
        int at = -1;
        for (String term : terms) {
            Matcher matcher = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(term) + "(?![\\p{L}\\p{N}])").matcher(lower);
            if (matcher.find() && (at < 0 || matcher.start() < at)) {
                at = matcher.start();
            }
        }
        int from = Math.max(0, at < 0 ? 0 : at - SNIPPET_CHARS / 3);
        int to = Math.min(flat.length(), from + SNIPPET_CHARS);
        String snippet = flat.substring(from, to).strip();
        return (from > 0 ? "…" : "") + snippet + (to < flat.length() ? "…" : "");
    }
}
