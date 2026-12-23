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
package io.github.jhipster.online.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.domain.JdlMetadata;
import io.github.jhipster.online.repository.JdlMetadataRepository;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A model's visibility is decided on the database's copy, not on the second-level cache's: once a model is made
 * private, a stale cached copy must not let another account read its new content. Not transactional, so that the
 * service runs its own transaction.
 */
@IntegrationTest
// The tests run without the second-level cache; production has it
@TestPropertySource(properties = "spring.jpa.properties.hibernate.cache.use_second_level_cache=true")
class JdlMetadataServiceIT {

    private String id;

    @Autowired
    private JdlMetadataService jdlMetadataService;

    @Autowired
    private JdlMetadataRepository jdlMetadataRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void publicModel() {
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated("user", null, List.of(new SimpleGrantedAuthority("ROLE_USER")))
        );
        try {
            id = jdlMetadataService.createJdl("Cache probe", "entity Shared", true).getId();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @AfterEach
    void cleanUp() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.update("delete from jdl where jdl_metadata_id = ?", id);
            jdbcTemplate.update("delete from jdl_metadata where id = ?", id);
        });
        Cache cache = cacheManager.getCache(JdlMetadata.class.getName());
        if (cache != null) {
            cache.clear();
        }
    }

    @Test
    void aStaleCachedVisibilityDoesNotExposeAPrivateModel() {
        // Loads the public model into the second-level cache
        assertThat(jdlMetadataRepository.findById(id)).hasValueSatisfying(m -> assertThat(m.isIsPublic()).isTrue());
        assertThat(jdlMetadataService.findReadableWithContent(id, "admin")).isPresent();

        // Made private with new content, by a writer the cache does not hear about (another instance, or a write
        // that committed before the cache entry was invalidated)
        // (the pool's connections do not auto-commit: each change runs in a transaction of its own)
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(jdbcTemplate.update("update jdl_metadata set is_public = false where id = ?", id)).isEqualTo(1);
            assertThat(jdbcTemplate.update("update jdl set content = ? where jdl_metadata_id = ?", "entity Secret", id)).isEqualTo(1);
        });
        assertThat(jdlMetadataRepository.findById(id)).hasValueSatisfying(m -> assertThat(m.isIsPublic()).isTrue());

        assertThat(jdlMetadataService.findReadableWithContent(id, "admin")).isEmpty();
        assertThat(jdlMetadataService.findReadableWithContent(id, "user")).hasValueSatisfying(model ->
            assertThat(model.content()).isEqualTo("entity Secret")
        );
    }

    private Boolean storedVisibility() {
        return jdbcTemplate.queryForObject("select is_public from jdl_metadata where id = ?", Boolean.class, id);
    }

    @Test
    void aContentSaveDoesNotWriteBackAStaleCachedVisibility() {
        assertThat(jdlMetadataRepository.findById(id)).isPresent();
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update("update jdl_metadata set is_public = false where id = ?", id)
        );

        assertThat(jdlMetadataService.updateOwned(id, "user", null, "entity Edited", null)).hasValueSatisfying(model ->
            assertThat(model.isIsPublic()).isFalse()
        );
        assertThat(storedVisibility()).isFalse();
    }

    @Test
    void aContentSaveDoesNotUndoAVisibilityChangeMadeWhileItRuns() throws Exception {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(jdlMetadataService.updateOwned(id, "user", null, "entity Edited", null)).isPresent();
            // The owner makes the model private from another request before this save commits
            Thread other = Thread.ofPlatform().start(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(inner ->
                    jdbcTemplate.update("update jdl_metadata set is_public = false where id = ?", id)
                )
            );
            try {
                other.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            assertThat(other.isAlive()).isFalse();
        });
        assertThat(storedVisibility()).isFalse();
        assertThat(jdbcTemplate.queryForObject("select content from jdl where jdl_metadata_id = ?", String.class, id)).isEqualTo(
            "entity Edited"
        );
    }
}
