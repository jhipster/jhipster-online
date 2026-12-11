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

package io.github.jhipster.online.mcp;

import static io.github.jhipster.online.mcp.JsonSchemas.array;
import static io.github.jhipster.online.mcp.JsonSchemas.bool;
import static io.github.jhipster.online.mcp.JsonSchemas.integer;
import static io.github.jhipster.online.mcp.JsonSchemas.nullable;
import static io.github.jhipster.online.mcp.JsonSchemas.object;
import static io.github.jhipster.online.mcp.JsonSchemas.props;
import static io.github.jhipster.online.mcp.JsonSchemas.string;

import io.github.jhipster.online.service.DocsIndex;
import io.github.jhipster.online.service.DocsSearchService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Search over the JHipster documentation site. */
@Component
public class McpDocsTools implements McpToolProvider {

    static final int MAX_QUERY_CHARS = 200;

    static final int DEFAULT_LIMIT = 5;

    static final int MAX_LIMIT = 10;

    private final DocsSearchService docsSearchService;

    public McpDocsTools(DocsSearchService docsSearchService) {
        this.docsSearchService = docsSearchService;
    }

    @Override
    public List<McpToolDefinition> tools() {
        if (!docsSearchService.isEnabled()) {
            return List.of();
        }
        return List.of(searchDocs());
    }

    private McpToolDefinition searchDocs() {
        Map<String, Object> result = object(
            props(
                "title",
                string("The page title."),
                "heading",
                string("The section heading; empty for the top of the page."),
                "url",
                string("Link to the section on the documentation site."),
                "snippet",
                string("Text around the first matching word.")
            ),
            "title",
            "heading",
            "url",
            "snippet"
        );
        return new McpToolDefinition(
            "search_docs",
            "Search the JHipster documentation",
            "Search the JHipster documentation (jhipster.tech) and return the best matching sections with links. jhipster.tech " +
                "documents the current JHipster release; JHipster Online runs " +
                McpReadTools.generatorVersion() +
                ". Use it to answer questions about options, deployment, microservices, security or upgrades, and cite the links. " +
                "For JDL syntax, the jdl skill is more complete.",
            object(
                props(
                    "query",
                    string("A few keywords, such as `oauth2 keycloak` or `kubernetes helm`.", MAX_QUERY_CHARS),
                    "limit",
                    integer("How many sections to return, 1 to " + MAX_LIMIT + ". Default " + DEFAULT_LIMIT + ".")
                ),
                "query"
            ),
            object(
                props(
                    "ready",
                    bool("Whether the documentation is indexed. When false, retry in a few minutes."),
                    "indexedAt",
                    nullable(string("When the index was built, ISO-8601.")),
                    "pages",
                    integer("Pages indexed."),
                    "generatorVersion",
                    string("The JHipster version JHipster Online runs."),
                    "results",
                    array("Best matches first.", result)
                ),
                "ready",
                "indexedAt",
                "pages",
                "generatorVersion",
                "results"
            ),
            Set.of(),
            true,
            this::callSearchDocs
        );
    }

    private McpToolResult callSearchDocs(McpCaller caller, Map<String, Object> arguments) {
        McpArguments args = new McpArguments(arguments);
        String query = args.requiredString("query");
        if (query.length() > MAX_QUERY_CHARS) {
            throw new IllegalArgumentException("The argument 'query' is longer than " + MAX_QUERY_CHARS + " characters.");
        }
        Integer limitArgument = args.optionalInteger("limit", 1, MAX_LIMIT);
        int limit = limitArgument == null ? DEFAULT_LIMIT : limitArgument;
        DocsSearchService.Status status = docsSearchService.status();
        List<DocsIndex.Hit> hits = status.ready() ? docsSearchService.search(query, limit) : List.of();
        List<Map<String, Object>> results = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (DocsIndex.Hit hit : hits) {
            DocsIndex.Section section = hit.section();
            results.add(Map.of("title", section.pageTitle(), "heading", section.heading(), "url", section.url(), "snippet", hit.snippet()));
            text.append("- ")
                .append(section.pageTitle())
                .append(section.heading().isEmpty() ? "" : " > " + section.heading())
                .append(" (")
                .append(section.url())
                .append(")\n  ")
                .append(hit.snippet())
                .append('\n');
        }
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("ready", status.ready());
        structured.put("indexedAt", status.builtAt() == null ? null : status.builtAt().toString());
        structured.put("pages", status.pages());
        structured.put("generatorVersion", McpReadTools.generatorVersion());
        structured.put("results", results);
        String message;
        if (!status.ready()) {
            message =
                "The JHipster documentation is still being indexed. Retry in a few minutes, or read " + status.source() + " directly.";
        } else if (results.isEmpty()) {
            message = "No section of the JHipster documentation matches \"" + query + "\". Try other keywords.";
        } else {
            message =
                results.size() +
                " section" +
                (results.size() == 1 ? "" : "s") +
                " of the JHipster documentation (current release; JHipster Online runs " +
                McpReadTools.generatorVersion() +
                "):\n" +
                text.toString().stripTrailing();
        }
        return McpToolResult.ok(message, structured);
    }
}
