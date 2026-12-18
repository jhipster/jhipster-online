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

import io.github.jhipster.online.domain.Jdl;
import io.github.jhipster.online.domain.JdlMetadata;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.JdlMetadataRepository;
import io.github.jhipster.online.repository.JdlRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.security.SecurityUtils;
import io.github.jhipster.online.service.dto.JdlMetadataDTO;
import io.github.jhipster.online.service.mapper.JdlMetadataMapper;
import java.nio.file.FileSystemException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service Implementation for managing JdlMetadata.
 */
@Service
@Transactional
public class JdlMetadataService {

    private final Logger log = LoggerFactory.getLogger(JdlMetadataService.class);

    private final JdlMetadataRepository jdlMetadataRepository;

    private final JdlRepository jdlRepository;

    private final UserRepository userRepository;

    private final JdlMetadataMapper jdlMetadataMapper;

    public JdlMetadataService(
        JdlMetadataRepository jdlMetadataRepository,
        JdlRepository jdlRepository,
        UserRepository userRepository,
        JdlMetadataMapper jdlMetadataMapper
    ) {
        this.jdlMetadataRepository = jdlMetadataRepository;
        this.jdlRepository = jdlRepository;
        this.userRepository = userRepository;
        this.jdlMetadataMapper = jdlMetadataMapper;
    }

    /**
     * Create a jdlMetadata and the associated JDL.
     *
     * @param jdlMetadata the entity to saveJdlMetadata
     * @return the persisted entity
     */
    public JdlMetadata create(JdlMetadata jdlMetadata, String content) {
        log.debug("Request to create JdlMetadata and JDL : {}", jdlMetadata);
        User currentUser = this.getUser();
        jdlMetadata.setUser(currentUser);
        jdlMetadata.setCreatedDate(Instant.now());
        jdlMetadata.setUpdatedDate(Instant.now());
        jdlMetadata.setIsPublic(false);
        String generatedRandomKey = UUID.randomUUID().toString();
        jdlMetadata.setId(generatedRandomKey);
        jdlMetadataRepository.save(jdlMetadata);
        Jdl jdl = new Jdl();
        jdl.setContent(content);
        jdl.setJdlMetadata(jdlMetadata);
        jdlRepository.save(jdl);
        return jdlMetadata;
    }

    /**
     * Creates a JDL model for the current user, shared by the website and the MCP endpoint.
     *
     * @param name the model name; a blank name becomes "New JDL Model"
     */
    public JdlMetadata createJdl(String name, String content) {
        return createJdl(name, content, false);
    }

    /**
     * Creates a JDL model for the current user with its visibility, in one transaction: a public model is never
     * left private, and no model is left behind, when a later step fails.
     */
    public JdlMetadata createJdl(String name, String content, boolean isPublic) {
        JdlMetadata jdlMetadata = new JdlMetadata();
        jdlMetadata.setName(name == null || name.isBlank() ? "New JDL Model" : name);
        JdlMetadata created = create(jdlMetadata, content);
        if (isPublic) {
            created.setIsPublic(true);
            jdlMetadataRepository.save(created);
        }
        return created;
    }

    /** A model the user owns, whether or not it is public; empty otherwise. */
    @Transactional(readOnly = true)
    public Optional<JdlMetadata> findOwned(String id, String userLogin) {
        if (id == null || userLogin == null) {
            return Optional.empty();
        }
        return jdlMetadataRepository
            .findById(id)
            .filter(jdlMetadata -> jdlMetadata.getUser() != null && userLogin.equals(jdlMetadata.getUser().getLogin()));
    }

    /** A model the user owns or that is public; empty otherwise. */
    @Transactional(readOnly = true)
    public Optional<JdlMetadata> findReadable(String id, String userLogin) {
        if (id == null) {
            return Optional.empty();
        }
        return jdlMetadataRepository.findById(id).filter(jdlMetadata -> isReadable(jdlMetadata, userLogin));
    }

    private static boolean isReadable(JdlMetadata jdlMetadata, String userLogin) {
        return (
            Boolean.TRUE.equals(jdlMetadata.isIsPublic()) ||
            (jdlMetadata.getUser() != null && userLogin != null && userLogin.equals(jdlMetadata.getUser().getLogin()))
        );
    }

    /**
     * A model the user owns or that is public, with its JDL text, both read in one transaction: the text is the one
     * saved with the visibility that allowed the read, even when the owner changes both meanwhile. Empty when the user
     * cannot read it; the content is null when the model has none. The model is read from the database, not from the
     * second-level cache, whose copy can be stale after a change of visibility (for up to its time to live on another
     * instance).
     */
    // Repeatable read, whatever the connection's default: both reads use one InnoDB snapshot
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<ReadableModel> findReadableWithContent(String id, String userLogin) {
        if (id == null) {
            return Optional.empty();
        }
        return jdlMetadataRepository
            .findOneFromDatabaseById(id)
            .filter(jdlMetadata -> isReadable(jdlMetadata, userLogin))
            .map(jdlMetadata -> new ReadableModel(jdlMetadata, findContent(id).orElse(null)));
    }

    /** A model and its JDL text, read together. */
    public record ReadableModel(JdlMetadata metadata, String content) {}

    /** The JDL text of a model, without any access check. */
    @Transactional(readOnly = true)
    public Optional<String> findContent(String id) {
        return jdlRepository.findOneByJdlMetadataId(id).map(Jdl::getContent);
    }

    /**
     * Updates a model the user owns: its content, and its name and visibility when given.
     *
     * @return the updated model, or empty when the user does not own it
     */
    public Optional<JdlMetadata> updateOwned(String id, String userLogin, String name, String content, Boolean isPublic) {
        // From the database, not the second-level cache: a stale cached visibility must not be the one written back
        Optional<JdlMetadata> owned =
            id == null || userLogin == null
                ? Optional.empty()
                : jdlMetadataRepository
                      .findOneFromDatabaseById(id)
                      .filter(jdlMetadata -> jdlMetadata.getUser() != null && userLogin.equals(jdlMetadata.getUser().getLogin()));
        if (owned.isEmpty()) {
            return Optional.empty();
        }
        JdlMetadata jdlMetadata = owned.get();
        Jdl jdl = jdlRepository.findOneByJdlMetadataId(id).orElseGet(() -> {
            Jdl created = new Jdl();
            created.setJdlMetadata(jdlMetadata);
            return created;
        });
        if (name != null && !name.isBlank()) {
            jdlMetadata.setName(name);
        }
        if (isPublic != null) {
            jdlMetadata.setIsPublic(isPublic);
        }
        jdlMetadata.setUpdatedDate(Instant.now());
        jdlMetadataRepository.save(jdlMetadata);
        jdl.setContent(content);
        jdlRepository.save(jdl);
        return Optional.of(jdlMetadata);
    }

    /**
     * Save a jdlMetadataDTO.
     *
     * @param jdlMetadataDTO the entity to saveJdlMetadata
     * @return the persisted entity
     */
    public JdlMetadataDTO saveJdlMetadata(JdlMetadataDTO jdlMetadataDTO) {
        log.debug("Request to save JdlMetadata : {}", jdlMetadataDTO);
        JdlMetadata jdlMetadata = jdlMetadataMapper.toEntity(jdlMetadataDTO);
        User user = this.getUser();
        if (jdlMetadata.getId() != null) {
            // Saving under an existing id must not take over, or change, someone else's model.
            jdlMetadataRepository.findById(jdlMetadata.getId()).ifPresent(this::requireOwner);
        }
        jdlMetadata.setUser(user);
        jdlMetadata = jdlMetadataRepository.save(jdlMetadata);
        return jdlMetadataMapper.toDto(jdlMetadata);
    }

    public void updateJdlContent(JdlMetadata jdlMetadata, String content) throws FileSystemException {
        log.debug("Request to update JDL : {}", jdlMetadata);
        requireOwner(jdlMetadata);
        jdlMetadata.setUpdatedDate(Instant.now());
        jdlMetadataRepository.save(jdlMetadata);
        Optional<Jdl> jdl = jdlRepository.findOneByJdlMetadataId(jdlMetadata.getId());
        if (jdl.isEmpty()) {
            throw new FileSystemException("Error creating updating the JDL, the JDL could not be found: " + jdlMetadata);
        }
        jdl.get().setContent(content);
    }

    /**
     *  Get all the jdlMetadata.
     *
     *  @return the list of entities
     */
    @Transactional(readOnly = true)
    public List<JdlMetadata> findAllForUser(User user) {
        log.debug("Request to get all JdlMetadata for user {}", user.getLogin());
        return jdlMetadataRepository.findAllByUserLogin(user.getLogin());
    }

    @Transactional(readOnly = true)
    public List<JdlMetadata> findAllForUser(User user, Sort sort) {
        log.debug("Request to get all JdlMetadata for user {}", user.getLogin());
        return jdlMetadataRepository.findAllByUserLogin(user.getLogin(), sort);
    }

    /**
     *  Get one jdlMetadata by id.
     *
     *  @param id the id of the entity
     *  @return the entity
     */
    @Transactional(readOnly = true)
    public Optional<JdlMetadata> findOne(String id) {
        log.debug("Request to get JdlMetadata : {}", id);
        Optional<JdlMetadata> jdlMetadata = jdlMetadataRepository.findById(id);
        if (jdlMetadata.isPresent() && jdlMetadata.get().isIsPublic() != null && Boolean.TRUE.equals(jdlMetadata.get().isIsPublic())) {
            return jdlMetadata;
        } else if (jdlMetadata.isPresent() && jdlMetadata.get().getUser().equals(this.getUser())) {
            return jdlMetadata;
        } else {
            throw new AccessDeniedException("Current user does not have access to this JDL file");
        }
    }

    /**
     *  Delete the  jdlMetadata by id.
     *
     *  @param id the id of the entity
     */
    public void delete(String id) throws FileSystemException {
        log.debug("Request to delete JdlMetadata : {}", id);
        // A public model is readable by anyone, but only its owner may delete it.
        this.findOne(id).ifPresent(this::requireOwner);
        Optional<Jdl> jdl = jdlRepository.findOneByJdlMetadataId(id);
        if (jdl.isEmpty()) {
            throw new FileSystemException("Error creating updating the JDL, the JDL could not be found: " + id);
        }
        jdlRepository.delete(jdl.get());
        jdlMetadataRepository.deleteById(id);
    }

    /**
     *  Delete all the jdlMetadata.
     *
     */
    @Transactional
    public void deleteAllForUser(User user) {
        log.debug("Request to delete all JdlMetadata for user {}", user.getLogin());
        jdlMetadataRepository.deleteAllByUserLogin(user.getLogin());
    }

    /** Public models are readable by anyone; only their owner may change or delete them. */
    private void requireOwner(JdlMetadata jdlMetadata) {
        User user = this.getUser();
        if (
            user == null ||
            user.getLogin() == null ||
            jdlMetadata.getUser() == null ||
            !user.getLogin().equals(jdlMetadata.getUser().getLogin())
        ) {
            throw new AccessDeniedException("Current user does not own this JDL file");
        }
    }

    private User getUser() {
        return userRepository.findOneByLogin(SecurityUtils.getCurrentUserLogin().orElse(null)).orElse(null);
    }
}
