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

import java.util.Map;

/** Reads tool arguments, failing with messages the caller can act on. */
final class McpArguments {

    private final Map<String, Object> arguments;

    McpArguments(Map<String, Object> arguments) {
        this.arguments = arguments == null ? Map.of() : arguments;
    }

    String requiredString(String name) {
        String value = optionalString(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("The argument '" + name + "' is required.");
        }
        return value;
    }

    String optionalString(String name) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String string)) {
            throw new IllegalArgumentException("The argument '" + name + "' must be a string.");
        }
        return string;
    }

    String optionalString(String name, int maxLength) {
        String value = optionalString(name);
        if (value != null && value.length() > maxLength) {
            throw new IllegalArgumentException("The argument '" + name + "' is longer than " + maxLength + " characters.");
        }
        return value;
    }

    Boolean optionalBoolean(String name) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Boolean bool)) {
            throw new IllegalArgumentException("The argument '" + name + "' must be true or false.");
        }
        return bool;
    }

    /** A whole number between min and max, or null when absent. */
    Integer optionalInteger(String name, int min, int max) {
        Object value = arguments.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue())) {
            throw new IllegalArgumentException("The argument '" + name + "' must be a whole number.");
        }
        double n = number.doubleValue();
        if (n < min || n > max) {
            throw new IllegalArgumentException("The argument '" + name + "' must be between " + min + " and " + max + ".");
        }
        return (int) n;
    }
}
