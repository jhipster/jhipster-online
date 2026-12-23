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

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.security.mcp.McpAccessDeniedHandler;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.CacheScope;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncPrompt;
import io.modelcontextprotocol.modern.server.feature.McpSyncPromptRepository;
import io.modelcontextprotocol.modern.server.feature.McpSyncResource;
import io.modelcontextprotocol.modern.server.feature.McpSyncResourceRepository;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.PromptsFeature;
import io.modelcontextprotocol.modern.server.feature.PromptsPage;
import io.modelcontextprotocol.modern.server.feature.ResourcesFeature;
import io.modelcontextprotocol.modern.server.feature.ResourcesPage;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds the MCP servers behind {@code /mcp}: one for revision 2026-07-28 (with the Skills extension)
 * and one for the earlier revisions, both serving the same tools, skill resources and prompts.
 */
@Configuration
public class McpServerConfiguration {

    /** How long clients may cache lists and skill files: one hour. */
    static final long CACHE_TTL_MS = 3_600_000L;

    static final String SERVER_NAME = "jhipster-online";

    static final String SERVER_TITLE = "JHipster Online";

    @Bean
    public ServletRegistrationBean<McpEndpointServlet> mcpEndpoint(
        ApplicationProperties applicationProperties,
        McpToolRegistry toolRegistry,
        SkillCatalog skillCatalog,
        McpAccessDeniedHandler accessDeniedHandler,
        ObjectMapper objectMapper
    ) {
        String path = applicationProperties.getMcp().getPath();
        McpJsonMapper jsonMapper = McpJsonDefaults.getMapper();
        String version = Optional.ofNullable(McpServerConfiguration.class.getPackage().getImplementationVersion()).orElse("dev");
        McpTransportContextExtractor<HttpServletRequest> contextExtractor = request -> callerContext();
        // A browser page may call /mcp only from an allowed origin (DNS rebinding protection, as the MCP transport
        // specification requires). Requests without an Origin header, from non-browser clients, pass.
        // Scheme and host are case-insensitive: compare in lower case, as the CORS check in front of /mcp does.
        ServerHttpHeaderValidator allowedOrigins = DefaultServerTransportSecurityValidator.builder()
            .allowedOrigins(applicationProperties.getMcp().mcpAllowedOrigins())
            .build();
        ServerHttpHeaderValidator originValidator = headers ->
            allowedOrigins.validate(
                new io.modelcontextprotocol.server.transport.HeaderAccessor() {
                    @Override
                    public List<String> getHeader(String name) {
                        List<String> values = headers.getHeader(name);
                        return values == null || !"Origin".equalsIgnoreCase(name)
                            ? values
                            : values
                                  .stream()
                                  .map(value -> value.toLowerCase(java.util.Locale.ROOT))
                                  .toList();
                    }

                    @Override
                    public List<String> getHeaderNames() {
                        return headers.getHeaderNames();
                    }
                }
            );

        // Revision 2026-07-28.
        McpServer modernServer = McpServer.builder()
            .serverInfo(McpSchema.Implementation.builder(SERVER_NAME, version).title(SERVER_TITLE).build())
            .instructions(McpInstructions.TEXT)
            .jsonMapper(jsonMapper)
            .feature(
                ToolsFeature.ofSync(
                    modernTools(toolRegistry),
                    jsonMapper,
                    McpJsonDefaults.getSchemaValidator(),
                    CACHE_TTL_MS,
                    CacheScope.PUBLIC
                )
            )
            .feature(ResourcesFeature.ofSync(modernResources(skillCatalog), jsonMapper, CACHE_TTL_MS, CacheScope.PUBLIC))
            .feature(PromptsFeature.ofSync(modernPrompts(skillCatalog), jsonMapper, CACHE_TTL_MS, CacheScope.PUBLIC))
            .feature(new SkillsFeature(skillCatalog, CACHE_TTL_MS))
            .discoverCache(CACHE_TTL_MS, CacheScope.PUBLIC)
            .build();
        HttpServletMcpTransport modernTransport = HttpServletMcpTransport.builder(modernServer)
            .jsonMapper(jsonMapper)
            .endpoint(path)
            .contextExtractor(contextExtractor)
            .httpHeaderValidator(originValidator)
            .maxRequestSize(McpEndpointServlet.MAX_BODY_BYTES)
            .build();

        // Earlier revisions (initialize handshake), served statelessly.
        HttpServletStatelessServerTransport legacyTransport = HttpServletStatelessServerTransport.builder()
            .jsonMapper(jsonMapper)
            .messageEndpoint(path)
            .contextExtractor(contextExtractor)
            .httpHeaderValidator(originValidator)
            .maxRequestSize(McpEndpointServlet.MAX_BODY_BYTES)
            .build();
        McpStatelessSyncServer legacyServer = io.modelcontextprotocol.server.McpServer.sync(legacyTransport)
            .serverInfo(io.modelcontextprotocol.spec.McpSchema.Implementation.builder(SERVER_NAME, version).title(SERVER_TITLE).build())
            .instructions(McpInstructions.TEXT)
            .jsonMapper(jsonMapper)
            .capabilities(
                io.modelcontextprotocol.spec.McpSchema.ServerCapabilities.builder()
                    .tools(false)
                    .resources(false, false)
                    .prompts(false)
                    .build()
            )
            .tools(legacyTools(toolRegistry))
            .resources(legacyResources(skillCatalog))
            .prompts(legacyPrompts(skillCatalog))
            .build();
        this.legacyServer = legacyServer;

        McpEndpointServlet servlet = new McpEndpointServlet(
            modernTransport,
            legacyTransport,
            toolRegistry,
            accessDeniedHandler,
            objectMapper
        );
        ServletRegistrationBean<McpEndpointServlet> registration = new ServletRegistrationBean<>(servlet, path);
        registration.setName("mcpEndpoint");
        registration.setAsyncSupported(true);
        registration.setLoadOnStartup(1);
        return registration;
    }

    /**
     * Keeps the legacy server reachable: it holds the handler its transport calls, and nothing else refers to it. Set once,
     * when the endpoint is built.
     */
    @SuppressWarnings("unused")
    private McpStatelessSyncServer legacyServer;

    /** The caller of the current request, as Spring Security authenticated its bearer token. */
    static McpTransportContext callerContext() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            McpCaller caller = new McpCaller(jwt.getName(), McpAccessDeniedHandler.grantedScopes(), jwt);
            return McpTransportContext.create(Map.of(McpCaller.CONTEXT_KEY, caller));
        }
        return McpTransportContext.create(Map.of());
    }

    static McpCaller caller(McpTransportContext context) {
        return context == null ? null : context.get(McpCaller.CONTEXT_KEY) instanceof McpCaller caller ? caller : null;
    }

    // Revision 2026-07-28

    private static McpSyncToolRepository modernTools(McpToolRegistry registry) {
        List<McpSchema.Tool> definitions = registry.all().stream().map(McpServerConfiguration::modernTool).toList();
        return new McpSyncToolRepository() {
            @Override
            public ToolsPage list(io.modelcontextprotocol.modern.server.McpRequestContext ctx, String cursor) {
                return ToolsPage.of(definitions);
            }

            @Override
            public McpSyncTool find(io.modelcontextprotocol.modern.server.McpRequestContext ctx, String name) {
                return registry
                    .find(name)
                    .map(tool ->
                        McpSyncTool.of(modernTool(tool), (context, request) -> {
                            McpToolResult result = registry.call(tool, caller(context.transportContext()), request.arguments());
                            McpSchema.CallToolResult.Builder builder = McpSchema.CallToolResult.builder()
                                .content(List.of(McpSchema.TextContent.builder(result.text()).build()))
                                .isError(result.error());
                            if (result.structuredContent() != null) {
                                builder.structuredContent(result.structuredContent());
                            }
                            if (result.meta() != null) {
                                builder.meta(result.meta());
                            }
                            return McpSyncResponse.result(builder.build());
                        })
                    )
                    .orElse(null);
            }
        };
    }

    private static McpSchema.Tool modernTool(McpToolDefinition tool) {
        return McpSchema.Tool.builder(tool.name(), tool.inputSchema())
            .title(tool.title())
            .description(tool.description())
            .outputSchema(tool.outputSchema())
            .annotations(
                McpSchema.ToolAnnotations.builder()
                    .title(tool.title())
                    .readOnlyHint(tool.readOnly())
                    .destructiveHint(!tool.readOnly())
                    .openWorldHint(tool.openWorld())
                    .build()
            )
            .meta(tool.meta())
            .build();
    }

    private static McpSyncResourceRepository modernResources(SkillCatalog catalog) {
        List<McpSchema.Resource> resources = new java.util.ArrayList<>(
            catalog
                .files()
                .stream()
                .map(file ->
                    McpSchema.Resource.builder(file.uri(), resourceName(catalog, file))
                        .description(description(catalog, file))
                        .mimeType(file.mimeType())
                        .size(file.size())
                        .build()
                )
                .toList()
        );
        for (McpApps.App app : McpApps.all()) {
            resources.add(
                McpSchema.Resource.builder(app.uri(), app.name())
                    .title(app.title())
                    .description(app.description())
                    .mimeType(McpApps.MIME_TYPE)
                    .size(app.size())
                    .meta(app.meta())
                    .build()
            );
        }
        return new McpSyncResourceRepository() {
            @Override
            public ResourcesPage list(io.modelcontextprotocol.modern.server.McpRequestContext ctx, String cursor) {
                return ResourcesPage.of(resources);
            }

            @Override
            public McpSyncResource find(io.modelcontextprotocol.modern.server.McpRequestContext ctx, String uri) {
                Optional<McpApps.App> app = McpApps.find(uri);
                if (app.isPresent()) {
                    McpApps.App found = app.get();
                    return McpSyncResource.of((context, request) ->
                        McpSyncResponse.result(
                            McpSchema.ReadResourceResult.builder(
                                List.of(
                                    McpSchema.TextResourceContents.builder(found.uri(), found.html())
                                        .mimeType(McpApps.MIME_TYPE)
                                        .meta(found.meta())
                                        .build()
                                )
                            )
                                .ttlMs(CACHE_TTL_MS)
                                .cacheScope(CacheScope.PUBLIC)
                                .build()
                        )
                    );
                }
                return catalog
                    .file(uri)
                    .map(file ->
                        McpSyncResource.of((context, request) -> {
                            McpSchema.ResourceContents contents =
                                file.text() != null
                                    ? McpSchema.TextResourceContents.builder(file.uri(), file.text()).mimeType(file.mimeType()).build()
                                    : McpSchema.BlobResourceContents.builder(file.uri(), Base64.getEncoder().encodeToString(file.bytes()))
                                          .mimeType(file.mimeType())
                                          .build();
                            return McpSyncResponse.result(
                                McpSchema.ReadResourceResult.builder(List.of(contents))
                                    .ttlMs(CACHE_TTL_MS)
                                    .cacheScope(CacheScope.PUBLIC)
                                    .build()
                            );
                        })
                    )
                    .orElse(null);
            }
        };
    }

    private static McpSyncPromptRepository modernPrompts(SkillCatalog catalog) {
        List<McpSchema.Prompt> prompts = catalog
            .skills()
            .stream()
            .map(skill -> McpSchema.Prompt.builder(skill.name()).title(promptTitle(skill)).description(skill.description()).build())
            .toList();
        return new McpSyncPromptRepository() {
            @Override
            public PromptsPage list(io.modelcontextprotocol.modern.server.McpRequestContext ctx, String cursor) {
                return PromptsPage.of(prompts);
            }

            @Override
            public McpSyncPrompt find(io.modelcontextprotocol.modern.server.McpRequestContext ctx, String name) {
                return catalog
                    .skillNamed(name)
                    .map(skill ->
                        McpSyncPrompt.of(
                            McpSchema.Prompt.builder(skill.name()).title(promptTitle(skill)).description(skill.description()).build(),
                            (context, request) ->
                                McpSyncResponse.result(
                                    McpSchema.GetPromptResult.builder(
                                        List.of(
                                            McpSchema.PromptMessage.builder(
                                                McpSchema.Role.USER,
                                                McpSchema.TextContent.builder(promptText(skill)).build()
                                            ).build()
                                        )
                                    )
                                        .description(skill.description())
                                        .build()
                                )
                        )
                    )
                    .orElse(null);
            }
        };
    }

    // Earlier revisions

    private static List<McpStatelessServerFeatures.SyncToolSpecification> legacyTools(McpToolRegistry registry) {
        return registry
            .all()
            .stream()
            .map(tool ->
                new McpStatelessServerFeatures.SyncToolSpecification(
                    io.modelcontextprotocol.spec.McpSchema.Tool.builder(tool.name(), tool.inputSchema())
                        .title(tool.title())
                        .description(tool.description())
                        .outputSchema(tool.outputSchema())
                        .annotations(
                            new io.modelcontextprotocol.spec.McpSchema.ToolAnnotations(
                                tool.title(),
                                tool.readOnly(),
                                !tool.readOnly(),
                                null,
                                tool.openWorld(),
                                null
                            )
                        )
                        .meta(tool.meta())
                        .build(),
                    (context, request) -> {
                        McpToolResult result = registry.call(tool, caller(context), request.arguments());
                        io.modelcontextprotocol.spec.McpSchema.CallToolResult.Builder builder =
                            io.modelcontextprotocol.spec.McpSchema.CallToolResult.builder()
                                .addTextContent(result.text())
                                .isError(result.error());
                        if (result.structuredContent() != null) {
                            builder.structuredContent(result.structuredContent());
                        }
                        if (result.meta() != null) {
                            builder.meta(result.meta());
                        }
                        return builder.build();
                    }
                )
            )
            .toList();
    }

    private static List<McpStatelessServerFeatures.SyncResourceSpecification> legacyResources(SkillCatalog catalog) {
        List<McpStatelessServerFeatures.SyncResourceSpecification> specifications = new java.util.ArrayList<>(
            legacySkillResources(catalog)
        );
        for (McpApps.App app : McpApps.all()) {
            specifications.add(
                new McpStatelessServerFeatures.SyncResourceSpecification(
                    new io.modelcontextprotocol.spec.McpSchema.Resource(
                        app.uri(),
                        app.name(),
                        app.title(),
                        app.description(),
                        McpApps.MIME_TYPE,
                        app.size(),
                        null,
                        app.meta()
                    ),
                    (context, request) ->
                        new io.modelcontextprotocol.spec.McpSchema.ReadResourceResult(
                            List.of(
                                new io.modelcontextprotocol.spec.McpSchema.TextResourceContents(
                                    app.uri(),
                                    McpApps.MIME_TYPE,
                                    app.html(),
                                    app.meta()
                                )
                            ),
                            null
                        )
                )
            );
        }
        return specifications;
    }

    private static List<McpStatelessServerFeatures.SyncResourceSpecification> legacySkillResources(SkillCatalog catalog) {
        return catalog
            .files()
            .stream()
            .map(file ->
                new McpStatelessServerFeatures.SyncResourceSpecification(
                    new io.modelcontextprotocol.spec.McpSchema.Resource(
                        file.uri(),
                        resourceName(catalog, file),
                        null,
                        description(catalog, file),
                        file.mimeType(),
                        file.size(),
                        null,
                        null,
                        null
                    ),
                    (context, request) ->
                        new io.modelcontextprotocol.spec.McpSchema.ReadResourceResult(
                            List.of(
                                file.text() != null
                                    ? new io.modelcontextprotocol.spec.McpSchema.TextResourceContents(
                                          file.uri(),
                                          file.mimeType(),
                                          file.text(),
                                          null
                                      )
                                    : new io.modelcontextprotocol.spec.McpSchema.BlobResourceContents(
                                          file.uri(),
                                          file.mimeType(),
                                          Base64.getEncoder().encodeToString(file.bytes()),
                                          null
                                      )
                            ),
                            null
                        )
                )
            )
            .toList();
    }

    private static List<McpStatelessServerFeatures.SyncPromptSpecification> legacyPrompts(SkillCatalog catalog) {
        return catalog
            .skills()
            .stream()
            .map(skill ->
                new McpStatelessServerFeatures.SyncPromptSpecification(
                    new io.modelcontextprotocol.spec.McpSchema.Prompt(
                        skill.name(),
                        promptTitle(skill),
                        skill.description(),
                        List.of(),
                        null,
                        null
                    ),
                    (context, request) ->
                        new io.modelcontextprotocol.spec.McpSchema.GetPromptResult(
                            skill.description(),
                            List.of(
                                new io.modelcontextprotocol.spec.McpSchema.PromptMessage(
                                    io.modelcontextprotocol.spec.McpSchema.Role.USER,
                                    new io.modelcontextprotocol.spec.McpSchema.TextContent(promptText(skill))
                                )
                            )
                        )
                )
            )
            .toList();
    }

    // Shared

    private static String description(SkillCatalog catalog, SkillCatalog.SkillFile file) {
        return catalog
            .skills()
            .stream()
            .filter(skill -> skill.skillMd() == file)
            .findFirst()
            .map(SkillCatalog.Skill::description)
            .orElse(null);
    }

    /** A skill's SKILL.md is named after the skill (SEP-2640); other files keep their file name. */
    private static String resourceName(SkillCatalog catalog, SkillCatalog.SkillFile file) {
        return catalog
            .skills()
            .stream()
            .filter(skill -> skill.skillMd() == file)
            .findFirst()
            .map(SkillCatalog.Skill::name)
            .orElse(file.name());
    }

    private static String promptTitle(SkillCatalog.Skill skill) {
        return "JHipster skill: " + skill.name();
    }

    /** A skill's instructions, as a prompt for clients without the Skills extension. */
    static String promptText(SkillCatalog.Skill skill) {
        String text = skill.skillMd().text();
        String body = text.replaceFirst("(?s)\\A---\\r?\\n.*?\\r?\\n---\\r?\\n", "").strip();
        return (
            "Follow the JHipster skill \"" +
            skill.name() +
            "\" below. Its relative links are resources under " +
            SkillCatalog.SCHEME +
            skill.path() +
            "/ on this server.\n\n" +
            body
        );
    }
}
