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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small builders for the JSON Schemas of tool inputs and outputs. */
final class JsonSchemas {

    private JsonSchemas() {}

    static Map<String, Object> object(Map<String, Object> properties, String... required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (required.length > 0) {
            schema.put("required", List.of(required));
        }
        schema.put("additionalProperties", false);
        return schema;
    }

    /** An object whose properties are described but may carry more. */
    static Map<String, Object> openObject(Map<String, Object> properties, String... required) {
        Map<String, Object> schema = object(properties, required);
        schema.remove("additionalProperties");
        return schema;
    }

    static Map<String, Object> props(Object... namesAndSchemas) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (int i = 0; i < namesAndSchemas.length; i += 2) {
            properties.put((String) namesAndSchemas[i], namesAndSchemas[i + 1]);
        }
        return properties;
    }

    static Map<String, Object> string(String description) {
        return schema("string", description);
    }

    static Map<String, Object> string(String description, int maxLength) {
        Map<String, Object> schema = string(description);
        schema.put("maxLength", maxLength);
        return schema;
    }

    static Map<String, Object> enumeration(String description, List<String> values) {
        Map<String, Object> schema = string(description);
        schema.put("enum", values);
        return schema;
    }

    static Map<String, Object> bool(String description) {
        return schema("boolean", description);
    }

    static Map<String, Object> integer(String description) {
        return schema("integer", description);
    }

    static Map<String, Object> array(String description, Map<String, Object> items) {
        Map<String, Object> schema = schema("array", description);
        schema.put("items", items);
        return schema;
    }

    static Map<String, Object> any(String description) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("description", description);
        return schema;
    }

    static Map<String, Object> nullable(Map<String, Object> schema) {
        Map<String, Object> copy = new LinkedHashMap<>(schema);
        copy.put("type", List.of(schema.get("type"), "null"));
        return copy;
    }

    private static Map<String, Object> schema(String type, String description) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", type);
        if (description != null) {
            schema.put("description", description);
        }
        return schema;
    }
}
