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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import io.github.jhipster.online.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/** Regression probes of the website's JDL REST API after the createJdl refactoring. */
@IntegrationTest
@AutoConfigureMockMvc
class JdlResourceProbeIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    private void tx(Runnable r) {
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(s -> r.run());
    }

    @AfterEach
    void cleanUp() {
        tx(() -> {
            for (String id : jdbcTemplate.queryForList(
                "select id from jdl_metadata where name like 'Probe rest%' or name = 'New JDL Model'",
                String.class
            )) {
                jdbcTemplate.update("delete from jdl where jdl_metadata_id = ?", id);
                jdbcTemplate.update("delete from jdl_metadata where id = ?", id);
            }
        });
    }

    private String create(String name, String content) throws Exception {
        MvcResult result = mockMvc
            .perform(
                post("/api/jdl")
                    .with(user("user").roles("USER"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":" + (name == null ? "null" : "\"" + name + "\"") + ",\"content\":\"" + content + "\"}")
            )
            .andReturn();
        System.out.println(
            "PROBE rest create " + name + " -> " + result.getResponse().getStatus() + " " + result.getResponse().getContentAsString()
        );
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return JsonMapper.builder().build().readTree(result.getResponse().getContentAsString()).get("id").asString();
    }

    @Test
    void createKeepsNameDefaultsAndOwner() throws Exception {
        String id = create("Probe rest one", "entity A");
        assertThat(jdbcTemplate.queryForObject("select name from jdl_metadata where id = ?", String.class, id)).isEqualTo("Probe rest one");
        assertThat(
            jdbcTemplate.queryForObject(
                "select u.login from jdl_metadata m join jhi_user u on u.id = m.user_id where m.id = ?",
                String.class,
                id
            )
        ).isEqualTo("user");
        String blank = create("", "entity B");
        assertThat(jdbcTemplate.queryForObject("select name from jdl_metadata where id = ?", String.class, blank)).isEqualTo(
            "New JDL Model"
        );
        MvcResult read = mockMvc.perform(get("/api/jdl/" + id).with(user("user").roles("USER"))).andReturn();
        assertThat(read.getResponse().getContentAsString()).contains("entity A");
    }
}
