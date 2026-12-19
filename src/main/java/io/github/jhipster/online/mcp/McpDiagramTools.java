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
import static io.github.jhipster.online.mcp.JsonSchemas.nullable;
import static io.github.jhipster.online.mcp.JsonSchemas.object;
import static io.github.jhipster.online.mcp.JsonSchemas.props;
import static io.github.jhipster.online.mcp.JsonSchemas.string;

import io.github.jhipster.online.service.JdlValidationService;
import io.github.jhipster.online.service.JdlValidationService.EntityModel;
import io.github.jhipster.online.service.JdlValidationService.Field;
import io.github.jhipster.online.service.JdlValidationService.Relationship;
import io.github.jhipster.online.service.RateLimitService;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Tools whose result an MCP App draws, with a text fallback for hosts without apps. */
@Component
public class McpDiagramTools implements McpToolProvider {

    private static final Logger log = LoggerFactory.getLogger(McpDiagramTools.class);

    private final JdlValidationService jdlValidationService;

    private final RateLimitService rateLimitService;

    public McpDiagramTools(JdlValidationService jdlValidationService, RateLimitService rateLimitService) {
        this.jdlValidationService = jdlValidationService;
        this.rateLimitService = rateLimitService;
    }

    @Override
    public List<McpToolDefinition> tools() {
        return List.of(showJdlDiagram());
    }

    private McpToolDefinition showJdlDiagram() {
        Map<String, Object> field = object(
            props("name", string(null), "type", string(null), "required", bool(null)),
            "name",
            "type",
            "required"
        );
        Map<String, Object> entity = object(props("name", string(null), "fields", array(null, field)), "name", "fields");
        Map<String, Object> relationship = object(
            props(
                "from",
                string("The entity that declares the relationship."),
                "name",
                string("The relationship's name in from."),
                "type",
                string("one-to-one, one-to-many, many-to-one or many-to-many, seen from from."),
                "to",
                string("The other entity, such as User for the built-in entity."),
                "inverseName",
                nullable(string("The relationship's name in to; null when it is unidirectional.")),
                "required",
                bool("Whether each from has a to."),
                "inverseRequired",
                bool("Whether the inverse side, in to, is required: each to has a from."),
                "builtIn",
                bool("Whether to is a built-in entity, such as User.")
            ),
            "from",
            "name",
            "type",
            "to",
            "inverseName",
            "required",
            "inverseRequired",
            "builtIn"
        );
        return new McpToolDefinition(
            "show_jdl_diagram",
            "Show a JDL diagram",
            "Draw the entities and relationships of a JDL as a diagram, checked by the generator's own parser (JHipster " +
                McpReadTools.generatorVersion() +
                "). Hosts that support MCP Apps show the diagram; others get a Mermaid erDiagram in the text result. " +
                "Use it when the user wants to see or review a data model. Nothing is generated or saved.",
            object(props("jdl", string("The whole JDL text, at most 256 KiB in UTF-8 bytes.", JdlValidationService.MAX_JDL_BYTES)), "jdl"),
            object(
                props(
                    "valid",
                    bool("Whether the generator accepted the JDL."),
                    "errors",
                    array("The generator's error messages.", string(null)),
                    "warnings",
                    array("The generator's warnings.", string(null)),
                    "entities",
                    array("Every entity, sorted by name.", entity),
                    "relationships",
                    array("Every relationship, once, from the side that declares it.", relationship),
                    "mermaid",
                    nullable(string("The same model as a Mermaid erDiagram; null when the JDL is not valid."))
                ),
                "valid",
                "errors",
                "warnings",
                "entities",
                "relationships",
                "mermaid"
            ),
            Set.of(),
            true,
            this::callShowJdlDiagram,
            null,
            McpApps.toolMeta(McpApps.JDL_DIAGRAM_URI)
        );
    }

    private McpToolResult callShowJdlDiagram(McpCaller caller, Map<String, Object> arguments) {
        String jdl = new McpArguments(arguments).requiredString("jdl");
        JdlValidationService.checkSize(jdl);
        rateLimitService.consumeGeneratorCall(caller.login());
        JdlValidationService.Result result;
        try {
            result = jdlValidationService.validate(jdl);
        } catch (IOException e) {
            log.info("JDL diagram could not run: {}", e.getMessage());
            return McpToolResult.error(McpReadTools.generatorUnavailable(e));
        }
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("valid", result.valid());
        structured.put("errors", result.errors());
        structured.put("warnings", result.warnings());
        List<Map<String, Object>> entities = new ArrayList<>();
        List<Map<String, Object>> relationships = new ArrayList<>();
        for (EntityModel model : result.models()) {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (Field f : model.fields()) {
                fields.add(Map.of("name", f.name(), "type", f.type(), "required", f.required()));
            }
            entities.add(Map.of("name", model.name(), "fields", fields));
            for (Relationship r : model.relationships()) {
                Map<String, Object> edge = new LinkedHashMap<>();
                edge.put("from", model.name());
                edge.put("name", r.name());
                edge.put("type", r.type());
                edge.put("to", r.otherEntity());
                edge.put("inverseName", r.inverseName());
                edge.put("required", r.required());
                edge.put("inverseRequired", r.inverseRequired());
                edge.put("builtIn", r.builtIn());
                relationships.add(edge);
            }
        }
        structured.put("entities", entities);
        structured.put("relationships", relationships);
        if (!result.valid()) {
            structured.put("mermaid", null);
            return McpToolResult.ok("The JDL is not valid, so there is no diagram:\n- " + String.join("\n- ", result.errors()), structured);
        }
        String mermaid = mermaid(result.models());
        structured.put("mermaid", mermaid);
        String text =
            entities.size() +
            " entit" +
            (entities.size() == 1 ? "y" : "ies") +
            " and " +
            relationships.size() +
            " relationship" +
            (relationships.size() == 1 ? "" : "s") +
            ". Hosts with MCP Apps show the diagram; here it is as Mermaid:\n\n```mermaid\n" +
            mermaid +
            "```" +
            (result.warnings().isEmpty() ? "" : "\nWarnings:\n- " + String.join("\n- ", result.warnings()));
        return McpToolResult.ok(text, structured);
    }

    /** The model as a Mermaid erDiagram, entities sorted by name, each relationship once. */
    static String mermaid(List<EntityModel> models) {
        StringBuilder out = new StringBuilder("erDiagram\n");
        for (EntityModel model : models) {
            out.append("  ").append(model.name());
            if (model.fields().isEmpty()) {
                out.append('\n');
                continue;
            }
            out.append(" {\n");
            for (Field f : model.fields()) {
                out.append("    ").append(f.type()).append(' ').append(f.name());
                if (f.required()) {
                    out.append(" \"required\"");
                }
                out.append('\n');
            }
            out.append("  }\n");
        }
        for (EntityModel model : models) {
            for (Relationship r : model.relationships()) {
                String label = r.inverseName() == null ? r.name() : r.name() + " / " + r.inverseName();
                out.append("  ")
                    .append(model.name())
                    .append(' ')
                    .append(cardinality(r.type(), r.required(), r.inverseRequired()))
                    .append(' ')
                    .append(r.otherEntity())
                    .append(" : \"")
                    .append(label.replace("\"", ""))
                    .append("\"\n");
            }
        }
        return out.toString();
    }

    /**
     * The Mermaid crow's foot for a relationship seen from its declaring side: required makes the other end mandatory,
     * inverseRequired the declaring end. A collection end is always zero or more: generator-jhipster 9.5.0 checks a
     * required collection only for null (@NotNull on an owning many-to-many, nothing on a one-to-many, no form
     * validator on either), so an empty one is valid.
     */
    static String cardinality(String type, boolean required, boolean inverseRequired) {
        String toOne = required ? "||" : "o|";
        String fromOne = inverseRequired ? "||" : "|o";
        String toMany = "o{";
        String fromMany = "}o";
        return switch (type) {
            case "one-to-one" -> fromOne + "--" + toOne;
            case "one-to-many" -> fromOne + "--" + toMany;
            case "many-to-one" -> fromMany + "--" + toOne;
            case "many-to-many" -> fromMany + "--" + toMany;
            default -> "||--||";
        };
    }
}
