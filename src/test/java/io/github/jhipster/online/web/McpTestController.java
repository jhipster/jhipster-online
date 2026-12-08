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

package io.github.jhipster.online.web;

import io.github.jhipster.online.security.mcp.McpAccessDeniedHandler;
import io.github.jhipster.online.security.mcp.McpScopes;
import java.security.Principal;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stands in for the MCP endpoint in security tests, until the real one exists.
 */
@RestController
public class McpTestController {

    @GetMapping("/mcp/test")
    public Map<String, Object> whoAmI(Principal principal) {
        return Map.of("login", principal.getName(), "scopes", McpAccessDeniedHandler.grantedScopes());
    }

    @GetMapping("/mcp/test/write")
    public Map<String, Object> write(Principal principal) {
        McpAccessDeniedHandler.requireScopes(McpScopes.JDL_WRITE);
        return Map.of("login", principal.getName());
    }
}
