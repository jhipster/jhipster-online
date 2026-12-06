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

package io.github.jhipster.online.security.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The OAuth scopes an MCP client can ask for, and what each one allows.
 */
public final class McpScopes {

    public static final String JDL_READ = "jdl:read";

    public static final String JDL_WRITE = "jdl:write";

    public static final String GIT_READ = "git:read";

    public static final String GIT_WRITE = "git:write";

    public static final String APP_GENERATE = "app:generate";

    /** Every scope, in the order the consent page shows them. */
    public static final List<String> ALL = List.of(JDL_READ, JDL_WRITE, GIT_READ, GIT_WRITE, APP_GENERATE);

    private static final Map<String, String> DESCRIPTIONS = new LinkedHashMap<>();

    static {
        DESCRIPTIONS.put(JDL_READ, "Read your saved JDL models and validate JDL");
        DESCRIPTIONS.put(JDL_WRITE, "Create and update your saved JDL models");
        DESCRIPTIONS.put(GIT_READ, "List the GitHub and GitLab organizations and repositories linked to your account");
        DESCRIPTIONS.put(GIT_WRITE, "Push generated code to your GitHub or GitLab repositories, and open pull or merge requests");
        DESCRIPTIONS.put(APP_GENERATE, "Generate applications and CI/CD files with JHipster");
    }

    private McpScopes() {}

    public static boolean isKnown(String scope) {
        return DESCRIPTIONS.containsKey(scope);
    }

    public static String describe(String scope) {
        return DESCRIPTIONS.getOrDefault(scope, scope);
    }
}
