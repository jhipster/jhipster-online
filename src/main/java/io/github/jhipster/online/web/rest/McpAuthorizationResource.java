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

package io.github.jhipster.online.web.rest;

import io.github.jhipster.online.security.SecurityUtils;
import io.github.jhipster.online.service.McpAuthorizationService;
import io.github.jhipster.online.service.McpAuthorizationService.McpClientAuthorization;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The AI assistants (MCP clients) the current user allowed to use the account.
 */
@RestController
@RequestMapping("/api/account/mcp-authorizations")
public class McpAuthorizationResource {

    private final McpAuthorizationService mcpAuthorizationService;

    public McpAuthorizationResource(McpAuthorizationService mcpAuthorizationService) {
        this.mcpAuthorizationService = mcpAuthorizationService;
    }

    @GetMapping
    public List<McpClientAuthorization> getAuthorizations() {
        return mcpAuthorizationService.findForUser(currentLogin());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revokeAuthorization(@PathVariable String id) {
        if (!mcpAuthorizationService.revoke(currentLogin(), id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    private static String currentLogin() {
        return SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }
}
