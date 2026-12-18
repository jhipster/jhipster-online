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

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Serializes the changes to the MCP grants of one user on the row of that user, whatever the isolation level of the
 * transaction: a revocation of all the user's grants and an authorization request that reuses a stored consent lock it
 * first, so one waits until the other commits.
 */
public final class McpGrantLock {

    private McpGrantLock() {}

    /**
     * Locks the row of the user with this login until the current transaction ends.
     *
     * @return false when no user has this login
     */
    public static boolean lock(JdbcTemplate jdbcTemplate, String login) {
        return !jdbcTemplate.queryForList("select id from jhi_user where login = ? for update", Long.class, login).isEmpty();
    }
}
