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
import static io.github.jhipster.online.mcp.JsonSchemas.enumeration;
import static io.github.jhipster.online.mcp.JsonSchemas.nullable;
import static io.github.jhipster.online.mcp.JsonSchemas.object;
import static io.github.jhipster.online.mcp.JsonSchemas.props;
import static io.github.jhipster.online.mcp.JsonSchemas.string;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Tools that advise from what the caller sends, without running the generator or reading the user's data. */
@Component
public class McpAdviceTools implements McpToolProvider {

    static final int MAX_FILE_BYTES = 64 * 1024;

    private final ObjectMapper objectMapper;

    public McpAdviceTools(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public List<McpToolDefinition> tools() {
        return List.of(upgradeAdvisor());
    }

    private McpToolDefinition upgradeAdvisor() {
        String target = McpReadTools.generatorVersion();
        return new McpToolDefinition(
            "upgrade_advisor",
            "Plan a JHipster upgrade",
            "Read a JHipster application's .yo-rc.json (and, better, its package.json, whose generator-jhipster version is the " +
                "one `jhipster upgrade` uses) and name the steps to upgrade it to JHipster " +
                target +
                ", the version JHipster Online runs: prerequisites, the command, what to check after, and when the migrate " +
                "blueprint is needed instead. Nothing is run: the user runs the steps on their machine, in the project.",
            object(
                props(
                    "yoRc",
                    string("Content of the project's .yo-rc.json.", MAX_FILE_BYTES),
                    "packageJson",
                    string("Content of the project's package.json. Optional, recommended.", MAX_FILE_BYTES)
                ),
                "yoRc"
            ),
            object(
                props(
                    "currentVersion",
                    nullable(string("The application's JHipster version, when found.")),
                    "versionSource",
                    nullable(string("Where the version was read: package.json or .yo-rc.json.")),
                    "targetVersion",
                    string(null),
                    "status",
                    enumeration(
                        "upgrade: `jhipster upgrade` applies; migrate: JHipster 7 or earlier, use the migrate blueprint; " +
                            "up-to-date; newer: the app is ahead of Online; unknown: no version found.",
                        List.of("upgrade", "migrate", "up-to-date", "newer", "unknown")
                    ),
                    "blueprints",
                    array(null, string(null)),
                    "steps",
                    array("In order.", string(null)),
                    "warnings",
                    array(null, string(null)),
                    "links",
                    array(null, string(null))
                ),
                "targetVersion",
                "status",
                "blueprints",
                "steps",
                "warnings",
                "links"
            ),
            Set.of(),
            true,
            (caller, arguments) -> {
                McpArguments args = new McpArguments(arguments);
                String yoRc = args.optionalString("yoRc", MAX_FILE_BYTES);
                String packageJson = args.optionalString("packageJson", MAX_FILE_BYTES);
                UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(objectMapper, yoRc, packageJson, target);
                Map<String, Object> structured = new LinkedHashMap<>();
                structured.put("currentVersion", advice.currentVersion());
                structured.put("versionSource", advice.versionSource());
                structured.put("targetVersion", advice.targetVersion());
                structured.put("status", advice.status());
                structured.put("blueprints", advice.blueprints());
                structured.put("steps", advice.steps());
                structured.put("warnings", advice.warnings());
                structured.put("links", advice.links());
                StringBuilder text = new StringBuilder();
                text.append("JHipster ")
                    .append(advice.currentVersion() == null ? "(unknown version)" : advice.currentVersion())
                    .append(" -> ")
                    .append(target)
                    .append(": ")
                    .append(advice.status())
                    .append('.');
                int number = 1;
                for (String step : advice.steps()) {
                    text.append('\n').append(number++).append(". ").append(step);
                }
                for (String warning : advice.warnings()) {
                    text.append("\nWarning: ").append(warning);
                }
                text.append("\nSee ").append(String.join(", ", advice.links()));
                return McpToolResult.ok(text.toString(), structured);
            }
        );
    }
}
