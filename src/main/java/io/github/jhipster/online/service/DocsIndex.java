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

    /**
     * The most page title and heading terms indexed per section, the title taking at most half: every section of a
     * page repeats the page title.
     */
    static final int MAX_HEADING_TERMS = 64;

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
        // Every section of a page has its title: tokenized once per page, up to half the cap, so that a long title
        // leaves room for the section's own heading
        Map<String, List<String>> titleTerms = new HashMap<>();
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            Map<String, Integer> frequencies = new HashMap<>();
            int length = 0;
            List<String> headingTerms = new ArrayList<>(
                titleTerms.computeIfAbsent(String.valueOf(section.pageTitle()), title -> tokens(title, MAX_HEADING_TERMS / 2))
            );
            headingTerms.addAll(tokens(section.heading(), MAX_HEADING_TERMS - headingTerms.size()));
            for (String token : headingTerms) {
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
            String url = hit.section().url();
            if (urls.add(url.contains("#") ? url.substring(0, url.indexOf('#')) : url)) {
                top.add(new Hit(hit.section(), hit.score(), snippet(hit.section().text(), terms)));
            }
        }
        return top;
    }

    /** Elements whose content is never documentation text. */
    private static final Set<String> DROPPED = Set.of(
        "script",
        "style",
        "nav",
        "footer",
        "aside",
        "svg",
        "noscript",
        "form",
        "button",
        "template"
    );

    /** Elements read as raw text up to their end tag (their content holds no tags). */
    private static final Set<String> RAW_TEXT = Set.of("script", "style", "textarea", "title");

    /** Elements whose start and end mark a line break in the text. */
    private static final Set<String> BLOCKS = Set.of(
        "p",
        "div",
        "li",
        "ul",
        "ol",
        "tr",
        "td",
        "th",
        "table",
        "pre",
        "br",
        "h4",
        "h5",
        "h6",
        "blockquote",
        "section",
        "dt",
        "dd"
    );

    /**
     * Splits a documentation page into sections at its h1 to h3 headings. When the page has a {@code main} or
     * {@code article} element, only its content is read. The scan is linear in the page size, whatever the markup.
     */
    public static List<Section> sections(String url, String html) {
        String base = url.contains("#") ? url.substring(0, url.indexOf('#')) : url;
        String contentElement = contentElement(html);
        Scanner scanner = new Scanner(html);

        List<Section> sections = new ArrayList<>();
        String pageTitle = null;
        StringBuilder text = new StringBuilder();
        StringBuilder headingText = null;
        String heading = "";
        String sectionUrl = base;
        String nextUrl = base;
        int contentDepth = 0;
        boolean contentDone = false;
        int dropDepth = 0;
        String dropped = null;
        // A header outside main/article is site chrome; one inside is part of the page.
        int chromeHeaderDepth = 0;

        for (Scanner.Token token = scanner.next(); token != null; token = scanner.next()) {
            switch (token.kind()) {
                case TEXT -> {
                    if (dropDepth > 0 || chromeHeaderDepth > 0 || (contentElement != null && (contentDepth == 0 || contentDone))) {
                        continue;
                    }
                    (headingText != null ? headingText : text).append(token.value());
                }
                case RAW -> {
                    if ("title".equals(token.name()) && pageTitle == null) {
                        pageTitle = decode(token.value()).replaceAll("\\s+", " ").strip();
                    }
                }
                case START -> {
                    String name = token.name();
                    if (dropDepth > 0) {
                        if (name.equals(dropped)) {
                            dropDepth++;
                        }
                        continue;
                    }
                    if (DROPPED.contains(name) && !token.selfClosing()) {
                        dropped = name;
                        dropDepth = 1;
                        continue;
                    }
                    if (name.equals(contentElement) && !contentDone) {
                        contentDepth++;
                        continue;
                    }
                    if ("header".equals(name) && (contentElement == null || contentDepth == 0)) {
                        chromeHeaderDepth++;
                        continue;
                    }
                    if (chromeHeaderDepth > 0 || (contentElement != null && (contentDepth == 0 || contentDone))) {
                        continue;
                    }
                    if (name.length() == 2 && name.charAt(0) == 'h' && name.charAt(1) >= '1' && name.charAt(1) <= '3') {
                        add(sections, pageTitle, heading, sectionUrl, text.toString());
                        text.setLength(0);
                        headingText = new StringBuilder();
                        String id = attribute(token.value(), "id");
                        nextUrl = id != null && !id.isBlank() ? base + "#" + id : base;
                    } else if (BLOCKS.contains(name)) {
                        (headingText != null ? headingText : text).append('\n');
                    }
                }
                case END -> {
                    String name = token.name();
                    if (dropDepth > 0) {
                        if (name.equals(dropped) && --dropDepth == 0) {
                            dropped = null;
                        }
                        continue;
                    }
                    if (name.equals(contentElement) && contentDepth > 0) {
                        if (--contentDepth == 0) {
                            contentDone = true;
                        }
                        continue;
                    }
                    if ("header".equals(name) && chromeHeaderDepth > 0) {
                        chromeHeaderDepth--;
                        continue;
                    }
                    if (
                        headingText != null && name.length() == 2 && name.charAt(0) == 'h' && name.charAt(1) >= '1' && name.charAt(1) <= '3'
                    ) {
                        heading = clean(headingText.toString()).replace('\n', ' ').strip();
                        sectionUrl = nextUrl;
                        headingText = null;
                    } else if (BLOCKS.contains(name)) {
                        (headingText != null ? headingText : text).append('\n');
                    }
                }
            }
        }
        if (headingText != null) {
            heading = clean(headingText.toString()).replace('\n', ' ').strip();
            sectionUrl = nextUrl;
        }
        add(sections, pageTitle, heading, sectionUrl, text.toString());
        // The title may come after the first sections in odd markup: give every section the page's title.
        String title = pageTitle == null || pageTitle.isEmpty() ? url : pageTitle;
        return sections
            .stream()
            .map(section -> new Section(title, section.heading(), section.url(), section.text()))
            .toList();
    }

    /**
     * {@code main} when the page has a main element, otherwise {@code article} when it has one, otherwise null. Read
     * from the elements themselves, so a {@code <main} inside a script or a comment does not count.
     */
    private static String contentElement(String html) {
        boolean article = false;
        // Skipped as the extraction skips them: a main inside a template is not the page's content
        int dropDepth = 0;
        String dropped = null;
        Scanner scanner = new Scanner(html);
        for (Scanner.Token token = scanner.next(); token != null; token = scanner.next()) {
            if (token.kind() == Scanner.Kind.START) {
                String name = token.name();
                if (dropDepth > 0) {
                    if (name.equals(dropped)) {
                        dropDepth++;
                    }
                } else if (DROPPED.contains(name) && !token.selfClosing()) {
                    dropped = name;
                    dropDepth = 1;
                } else if ("main".equals(name)) {
                    return "main";
                } else {
                    article |= "article".equals(name);
                }
            } else if (token.kind() == Scanner.Kind.END && dropDepth > 0 && token.name().equals(dropped) && --dropDepth == 0) {
                dropped = null;
            }
        }
        return article ? "article" : null;
    }

    /** The value of an attribute, matched by its whole name, from the attributes of a start tag; null when absent. */
    static String attribute(String attributes, String wanted) {
        int length = attributes.length();
        int i = 0;
        while (i < length) {
            while (i < length && (Character.isWhitespace(attributes.charAt(i)) || attributes.charAt(i) == '/')) {
                i++;
            }
            int nameStart = i;
            while (i < length && !Character.isWhitespace(attributes.charAt(i)) && "=/".indexOf(attributes.charAt(i)) < 0) {
                i++;
            }
            if (i == nameStart) {
                i++;
                continue;
            }
            String name = attributes.substring(nameStart, i);
            while (i < length && Character.isWhitespace(attributes.charAt(i))) {
                i++;
            }
            String value = "";
            if (i < length && attributes.charAt(i) == '=') {
                i++;
                while (i < length && Character.isWhitespace(attributes.charAt(i))) {
                    i++;
                }
                if (i < length && (attributes.charAt(i) == '"' || attributes.charAt(i) == '\'')) {
                    char quote = attributes.charAt(i);
                    int close = attributes.indexOf(quote, i + 1);
                    int end = close < 0 ? length : close;
                    value = attributes.substring(i + 1, end);
                    i = close < 0 ? length : close + 1;
                } else {
                    int valueStart = i;
                    while (i < length && !Character.isWhitespace(attributes.charAt(i))) {
                        i++;
                    }
                    value = attributes.substring(valueStart, i);
                }
            }
            if (name.equalsIgnoreCase(wanted)) {
                return decode(value);
            }
        }
        return null;
    }

    private static void add(List<Section> sections, String pageTitle, String heading, String url, String rawText) {
        String text = clean(rawText).strip();
        if (text.isEmpty() && heading.isEmpty()) {
            return;
        }
        if (text.length() > MAX_SECTION_CHARS) {
            text = text.substring(0, pairSafe(text, MAX_SECTION_CHARS));
        }
        sections.add(new Section(pageTitle, heading, url, text));
    }

    /** Decodes entities and folds white space, keeping one line per block. */
    private static String clean(String text) {
        String decoded = decode(text);
        decoded = SPACES.matcher(decoded).replaceAll(" ");
        decoded = decoded.replaceAll(" *\n *", "\n");
        return BLANK_LINES.matcher(decoded).replaceAll("\n");
    }

    /** The visible text of an HTML fragment, one line per block. */
    static String text(String html) {
        StringBuilder out = new StringBuilder();
        Scanner scanner = new Scanner(html);
        for (Scanner.Token token = scanner.next(); token != null; token = scanner.next()) {
            if (token.kind() == Scanner.Kind.TEXT) {
                out.append(token.value());
            } else if ((token.kind() == Scanner.Kind.START || token.kind() == Scanner.Kind.END) && BLOCKS.contains(token.name())) {
                out.append('\n');
            }
        }
        return clean(out.toString());
    }

    /**
     * A forgiving HTML tokenizer whose cost is linear in the input: every search for a delimiter remembers where it
     * ended, so markup without closing delimiters cannot make it scan the rest of the page again and again.
     */
    static final class Scanner {

        enum Kind {
            TEXT,
            START,
            END,
            RAW,
        }

        /** {@code value} is the text, the raw content, or the attributes of a start tag. */
        record Token(Kind kind, String name, String value, boolean selfClosing) {}

        private final String html;

        final String lower;

        private int position;

        private final Map<String, int[]> searches = new HashMap<>();

        /** Tags that start before it end at their first '>': a quote that never closed was found further on. */
        private int plainUntil = -1;

        Scanner(String html) {
            this.html = html;
            this.lower = lowerKeepingLength(html);
        }

        /** The index of {@code needle} at or after {@code from}, or -1; amortized linear over a scan. */
        private int find(String needle, int from) {
            int[] last = searches.get(needle);
            if (last != null && from >= last[0] && (last[1] == -1 || last[1] >= from)) {
                return last[1];
            }
            int found = lower.indexOf(needle, from);
            searches.put(needle, new int[] { from, found });
            return found;
        }

        Token next() {
            int length = html.length();
            while (position < length) {
                Token token = step(length);
                if (token != null) {
                    return token;
                }
            }
            return null;
        }

        /**
         * The '>' that ends the tag starting at {@code from}, skipping those inside quoted attribute values; with a
         * quote that never closes, the first '>', for this tag and every later one. -1 when there is none.
         */
        private int tagEnd(int from) {
            int first = find(">", from);
            if (first == -1 || from < plainUntil) {
                return first;
            }
            int i = from;
            int gt = first;
            while (gt != -1) {
                // Only the quotes before this '>' matter, so the search for one never goes past it
                int quote = i;
                while (quote < gt && html.charAt(quote) != '"' && html.charAt(quote) != '\'') {
                    quote++;
                }
                if (quote == gt) {
                    return gt;
                }
                int close = html.indexOf(html.charAt(quote), quote + 1);
                if (close == -1) {
                    // Nothing after this quote closes it: the tags that follow are read without quotes, so the
                    // recovery does not scan the rest of the page again for each of them
                    plainUntil = html.length();
                    return first;
                }
                i = close + 1;
                gt = find(">", i);
            }
            return -1;
        }

        /** Reads one item; null for something to skip (a comment, a doctype, a stray '<'). */
        private Token step(int length) {
            int lt = find("<", position);
            if (lt != position) {
                int end = lt == -1 ? length : lt;
                Token text = new Token(Kind.TEXT, null, html.substring(position, end), false);
                position = end;
                return text;
            }
            if (lower.startsWith("<!--", position)) {
                int close = find("-->", position + 4);
                position = close == -1 ? length : close + 3;
                return null;
            }
            int gt = tagEnd(position + 1);
            if (gt == -1) {
                Token text = new Token(Kind.TEXT, null, html.substring(position), false);
                position = length;
                return text;
            }
            String inside = html.substring(position + 1, gt);
            position = gt + 1;
            boolean end = inside.startsWith("/");
            int nameStart = end ? 1 : 0;
            int nameEnd = nameStart;
            while (nameEnd < inside.length() && (Character.isLetterOrDigit(inside.charAt(nameEnd)) || inside.charAt(nameEnd) == '-')) {
                nameEnd++;
            }
            if (nameEnd == nameStart) {
                // <!doctype>, <?xml?> or a stray '<': not an element.
                return null;
            }
            String name = inside.substring(nameStart, nameEnd).toLowerCase(Locale.ROOT);
            if (end) {
                return new Token(Kind.END, name, "", false);
            }
            boolean selfClosing = inside.endsWith("/");
            if (RAW_TEXT.contains(name) && !selfClosing) {
                int close = find("</" + name, position);
                int contentEnd = close == -1 ? length : close;
                String content = html.substring(position, contentEnd);
                if (close == -1) {
                    position = length;
                } else {
                    int closeGt = find(">", close);
                    position = closeGt == -1 ? length : closeGt + 1;
                }
                return new Token(Kind.RAW, name, content, false);
            }
            return new Token(Kind.START, name, inside.substring(nameEnd), selfClosing);
        }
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
        return tokens(text, Integer.MAX_VALUE);
    }

    /** The first {@code max} tokens of the text, without reading past them. */
    static List<String> tokens(String text, int max) {
        List<String> tokens = new ArrayList<>();
        if (max <= 0 || text == null) {
            return tokens;
        }
        Matcher matcher = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (tokens.size() < max && matcher.find()) {
            String token = matcher.group();
            if (token.length() > 1 || Character.isDigit(token.charAt(0))) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    /**
     * Lower case, one char at a time, so every index in the result is the same index in the text: {@link
     * String#toLowerCase} can change the length ("İ" becomes two chars), and the indexes found in its result would then
     * be off in the text.
     */
    static String lowerKeepingLength(String text) {
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            chars[i] = Character.toLowerCase(chars[i]);
        }
        return new String(chars);
    }

    /**
     * The index, or the one before it, so that a cut there does not split a surrogate pair: an emoji or another
     * character outside the Basic Multilingual Plane is kept whole or left out, never half.
     */
    static int pairSafe(String text, int index) {
        return index > 0 &&
            index < text.length() &&
            Character.isHighSurrogate(text.charAt(index - 1)) &&
            Character.isLowSurrogate(text.charAt(index))
            ? index - 1
            : index;
    }

    /** About {@value #SNIPPET_CHARS} characters around the first query term in the text. */
    static String snippet(String text, Set<String> terms) {
        String flat = text.replace('\n', ' ');
        // The words of the text, tokenized as the ranking tokenizes them, at their offsets in the text: lower casing
        // can split a word (the dotted capital I of "İsmail" becomes an "i" and a combining dot, so its only term is
        // "smail"), so each word of the text is matched by its own terms
        int at = -1;
        Matcher word = TOKEN.matcher(flat);
        while (at < 0 && word.find()) {
            for (String token : tokens(word.group())) {
                if (terms.contains(token)) {
                    at = word.start();
                    break;
                }
            }
        }
        int from = pairSafe(flat, Math.max(0, at < 0 ? 0 : at - SNIPPET_CHARS / 3));
        int to = pairSafe(flat, Math.min(flat.length(), from + SNIPPET_CHARS));
        String snippet = flat.substring(from, to).strip();
        return (from > 0 ? "…" : "") + snippet + (to < flat.length() ? "…" : "");
    }
}
