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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.jhipster.online.JhonlineApp;
import io.github.jhipster.online.domain.JdlMetadata;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Only the owner of a JDL model may change, re-save or delete it. "user" owns the models; "mallory" is a second
 * ordinary account (ROLE_USER only).
 */
@AutoConfigureMockMvc
@SpringBootTest(classes = JhonlineApp.class)
class JdlOwnershipIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CacheManager cacheManager;

    private final List<String> createdJdlIds = new ArrayList<>();

    @BeforeEach
    void secondAccount() {
        if (userRepository.findOneByLogin("mallory").isEmpty()) {
            User mallory = new User();
            mallory.setLogin("mallory");
            mallory.setPassword("$2a$10$VEjxo0jq2YG9Rbk2HmX9S.k1uZBGYUHdUcid3g/vfiEl7lwWgOH/K");
            mallory.setEmail("mallory@localhost");
            mallory.setActivated(true);
            userRepository.saveAndFlush(mallory);
        }
    }

    @AfterEach
    void cleanup() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (String id : createdJdlIds) {
                jdbcTemplate.update("delete from jdl where jdl_metadata_id = ?", id);
                jdbcTemplate.update("delete from jdl_metadata where id = ?", id);
            }
            jdbcTemplate.update("delete from jhi_user where login = 'mallory'");
        });
        createdJdlIds.clear();
        if (cacheManager.getCache(JdlMetadata.class.getName()) != null) {
            Objects.requireNonNull(cacheManager.getCache(JdlMetadata.class.getName())).clear();
        }
        if (cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE) != null) {
            Objects.requireNonNull(cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE)).clear();
        }
    }

    private String createAsUser(String name, String content) throws Exception {
        MvcResult result = mockMvc
            .perform(
                post("/api/jdl")
                    .with(user("user").roles("USER"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"" + name + "\",\"content\":\"" + content + "\"}")
            )
            .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        String id = new ObjectMapper().readTree(result.getResponse().getContentAsString()).get("id").asText();
        createdJdlIds.add(id);
        return id;
    }

    private String owner(String id) {
        return jdbcTemplate.queryForObject(
            "select u.login from jdl_metadata m join jhi_user u on u.id = m.user_id where m.id = ?",
            String.class,
            id
        );
    }

    /** PUT /api/jdl-metadata with another user's id must not take the model over or expose its content. */
    @Test
    void anotherUserCannotTakeOverAModel() throws Exception {
        String id = createAsUser("Repro private", "entity Secret");
        assertThat(owner(id)).isEqualTo("user");
        assertThat(
            mockMvc
                .perform(get("/api/jdl/" + id).with(user("mallory").roles("USER")))
                .andReturn()
                .getResponse()
                .getStatus()
        ).isNotEqualTo(200);

        MvcResult takeover = mockMvc
            .perform(
                put("/api/jdl-metadata")
                    .with(user("mallory").roles("USER"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"id\":\"" + id + "\",\"name\":\"Repro private\",\"public\":false}")
            )
            .andReturn();
        assertThat(takeover.getResponse().getStatus()).isEqualTo(403);
        assertThat(owner(id)).isEqualTo("user");

        MvcResult read = mockMvc.perform(get("/api/jdl/" + id).with(user("mallory").roles("USER"))).andReturn();
        assertThat(read.getResponse().getContentAsString()).doesNotContain("entity Secret");
    }

    /** PUT and DELETE /api/jdl/{id} require ownership, so another user cannot overwrite or delete a public model. */
    @Test
    void anotherUserCannotOverwriteOrDeleteAPublicModel() throws Exception {
        String id = createAsUser("Repro public", "entity Original");
        // The current API cannot set is_public (the DTO property "public" is not mapped to the entity's isPublic),
        // so a public row is simulated directly in the database, committed.
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update("update jdl_metadata set is_public = true where id = ?", id)
        );
        if (cacheManager.getCache(JdlMetadata.class.getName()) != null) {
            Objects.requireNonNull(cacheManager.getCache(JdlMetadata.class.getName())).clear();
        }

        MvcResult overwrite = mockMvc
            .perform(
                put("/api/jdl/" + id)
                    .with(user("mallory").roles("USER"))
                    .with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"x\",\"content\":\"entity Overwritten\"}")
            )
            .andReturn();
        String content = jdbcTemplate.queryForObject("select content from jdl where jdl_metadata_id = ?", String.class, id);
        assertThat(overwrite.getResponse().getStatus()).isEqualTo(403);
        assertThat(content).isEqualTo("entity Original");

        MvcResult removal = mockMvc
            .perform(
                delete("/api/jdl/" + id)
                    .with(user("mallory").roles("USER"))
                    .with(csrf())
            )
            .andReturn();
        Integer left = jdbcTemplate.queryForObject("select count(*) from jdl_metadata where id = ?", Integer.class, id);
        assertThat(removal.getResponse().getStatus()).isEqualTo(403);
        assertThat(left).isEqualTo(1);
    }
}
