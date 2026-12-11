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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.McpSchema.CacheScope;
import io.modelcontextprotocol.modern.McpSchema.CacheableResult;
import io.modelcontextprotocol.modern.McpSchema.Result;
import io.modelcontextprotocol.modern.McpSchema.ResultType;
import io.modelcontextprotocol.modern.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.modern.server.McpAsyncResponse;
import io.modelcontextprotocol.modern.server.McpFeature;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import reactor.core.publisher.Mono;

/**
 * The MCP Skills extension ({@code io.modelcontextprotocol/skills}, SEP-2640): {@code skills/list},
 * {@code skills/get} and {@code resources/directory/read}, answered from the {@link SkillCatalog}.
 * The skill files themselves are read with {@code resources/read}.
 */
public class SkillsFeature implements McpFeature {

    public static final String EXTENSION_ID = "io.modelcontextprotocol/skills";

    public static final String METHOD_SKILLS_LIST = "skills/list";

    public static final String METHOD_SKILLS_GET = "skills/get";

    public static final String METHOD_DIRECTORY_READ = "resources/directory/read";

    private final SkillCatalog catalog;

    private final long ttlMs;

    public SkillsFeature(SkillCatalog catalog, long ttlMs) {
        this.catalog = catalog;
        this.ttlMs = ttlMs;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SkillsListResult(
        @JsonProperty("resultType") String resultType,
        @JsonProperty("skills") List<Map<String, Object>> skills,
        @JsonProperty("nextCursor") String nextCursor,
        @JsonProperty("ttlMs") Long ttlMs,
        @JsonProperty("cacheScope") CacheScope cacheScope,
        @JsonProperty("_meta") Map<String, Object> meta
    ) implements CacheableResult {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SkillsGetResult(
        @JsonProperty("resultType") String resultType,
        @JsonProperty("skill") Map<String, Object> skill,
        @JsonProperty("ttlMs") Long ttlMs,
        @JsonProperty("cacheScope") CacheScope cacheScope,
        @JsonProperty("_meta") Map<String, Object> meta
    ) implements CacheableResult {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DirectoryReadResult(
        @JsonProperty("resultType") String resultType,
        @JsonProperty("resources") List<Map<String, Object>> resources,
        @JsonProperty("nextCursor") String nextCursor,
        @JsonProperty("ttlMs") Long ttlMs,
        @JsonProperty("cacheScope") CacheScope cacheScope,
        @JsonProperty("_meta") Map<String, Object> meta
    ) implements CacheableResult {}

    @Override
    public Set<String> methods() {
        return Set.of(METHOD_SKILLS_LIST, METHOD_SKILLS_GET, METHOD_DIRECTORY_READ);
    }

    @Override
    public void capabilities(ServerCapabilities.Builder builder) {
        builder.extension(EXTENSION_ID, Map.of("directoryRead", true));
    }

    @Override
    public Mono<? extends McpAsyncResponse<? extends Result>> handle(McpRequestContext ctx, Object params) {
        return Mono.fromCallable(() -> McpAsyncResponse.<Result>result(answer(ctx.method(), asMap(params))));
    }

    private Result answer(String method, Map<?, ?> params) {
        return switch (method) {
            case METHOD_SKILLS_LIST -> {
                rejectCursor(params);
                yield new SkillsListResult(
                    ResultType.COMPLETE,
                    catalog.skills().stream().map(SkillsFeature::entry).toList(),
                    null,
                    ttlMs,
                    CacheScope.PUBLIC,
                    null
                );
            }
            case METHOD_SKILLS_GET -> {
                String uri = requiredUri(params);
                SkillCatalog.Skill skill = catalog.skill(uri).orElseThrow(() -> McpException.invalidParams("Unknown skill: " + uri));
                yield new SkillsGetResult(ResultType.COMPLETE, entry(skill), ttlMs, CacheScope.PUBLIC, null);
            }
            case METHOD_DIRECTORY_READ -> {
                rejectCursor(params);
                String uri = requiredUri(params);
                List<Map<String, Object>> resources = catalog
                    .directory(uri)
                    .orElseThrow(() -> McpException.invalidParams("Not a directory: " + uri))
                    .stream()
                    .map(SkillsFeature::directoryEntry)
                    .toList();
                yield new DirectoryReadResult(ResultType.COMPLETE, resources, null, ttlMs, CacheScope.PUBLIC, null);
            }
            default -> throw McpException.invalidParams("Unsupported method: " + method);
        };
    }

    /** A skill entry of {@code skills/list} and {@code skills/get}. */
    static Map<String, Object> entry(SkillCatalog.Skill skill) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("uri", skill.uri());
        entry.put("frontmatter", skill.frontmatter());
        entry.put(
            "resources",
            skill
                .files()
                .stream()
                .map(file -> Map.<String, Object>of("uri", file.uri(), "digest", file.digest(), "size", file.size()))
                .toList()
        );
        return entry;
    }

    private static Map<String, Object> directoryEntry(SkillCatalog.DirectoryEntry entry) {
        Map<String, Object> resource = new LinkedHashMap<>();
        resource.put("uri", entry.uri());
        resource.put("name", entry.name());
        resource.put("mimeType", entry.mimeType());
        return resource;
    }

    private static Map<?, ?> asMap(Object params) {
        if (params instanceof Map<?, ?> map) {
            return map;
        }
        throw McpException.invalidParams("params must be an object");
    }

    private static String requiredUri(Map<?, ?> params) {
        if (params.get("uri") instanceof String uri && !uri.isBlank()) {
            return uri;
        }
        throw McpException.invalidParams("params.uri is required");
    }

    /** Everything fits on one page, so no cursor is ever handed out. */
    private static void rejectCursor(Map<?, ?> params) {
        if (params.get("cursor") != null) {
            throw McpException.invalidParams("Invalid cursor");
        }
    }
}
