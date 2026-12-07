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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * MCP Apps (SEP-1865) that JHipster Online serves: HTML views that a host renders in a sandboxed
 * frame for a tool's result. Each is a {@code ui://} resource, loaded once from
 * {@code classpath:/mcp-apps/}, and needs no network access.
 */
public final class McpApps {

    /** The MIME type of an MCP App's HTML. */
    public static final String MIME_TYPE = "text/html;profile=mcp-app";

    public static final String JDL_DIAGRAM_URI = "ui://jhipster-online/jdl-diagram.html";

    public record App(String uri, String name, String title, String description, String html) {
        /** The resource's {@code _meta}: a border around the frame, and no outside domain. */
        public Map<String, Object> meta() {
            return Map.of("ui", Map.of("prefersBorder", true));
        }

        public long size() {
            return html.getBytes(StandardCharsets.UTF_8).length;
        }
    }

    private static final List<App> APPS = List.of(
        new App(
            JDL_DIAGRAM_URI,
            "jdl-diagram",
            "JDL entity diagram",
            "Draws the entities and relationships that show_jdl_diagram returns.",
            read("jdl-diagram.html")
        )
    );

    private McpApps() {}

    public static List<App> all() {
        return APPS;
    }

    public static Optional<App> find(String uri) {
        return APPS.stream()
            .filter(app -> app.uri().equals(uri))
            .findFirst();
    }

    /** A tool's {@code _meta} that names the app to render its result, in the current and the earlier form. */
    public static Map<String, Object> toolMeta(String uri) {
        return Map.of("ui", Map.of("resourceUri", uri), "ui/resourceUri", uri);
    }

    private static String read(String file) {
        try (InputStream in = McpApps.class.getResourceAsStream("/mcp-apps/" + file)) {
            if (in == null) {
                throw new IllegalStateException("Missing MCP App classpath:/mcp-apps/" + file);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
