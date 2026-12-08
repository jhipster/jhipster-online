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
import static org.mockito.Mockito.when;

import io.github.jhipster.online.JhonlineApp;
import io.github.jhipster.online.config.Constants;
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import io.github.jhipster.online.repository.GenerationTaskRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.service.dto.UserDTO;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tech.jhipster.security.RandomUtil;

/**
 * Integration tests for {@link UserService}.
 */
@SpringBootTest(classes = JhonlineApp.class)
@Transactional
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserServiceIT {

    private static final String DEFAULT_LOGIN = "johndoe";

    private static final String DEFAULT_EMAIL = "johndoe@localhost";

    private static final String DEFAULT_FIRSTNAME = "john";

    private static final String DEFAULT_LASTNAME = "doe";

    private static final String DEFAULT_IMAGEURL = "http://placehold.it/50x50";

    private static final String DEFAULT_LANGKEY = "dummy";

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserService userService;

    @Autowired
    private AuditingHandler auditingHandler;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private GenerationTaskRepository generationTaskRepository;

    @Mock
    private DateTimeProvider dateTimeProvider;

    private User user;

    @BeforeEach
    public void init() {
        user = new User();
        user.setLogin(DEFAULT_LOGIN);
        user.setPassword(RandomStringUtils.random(60));
        user.setActivated(true);
        user.setEmail(DEFAULT_EMAIL);
        user.setFirstName(DEFAULT_FIRSTNAME);
        user.setLastName(DEFAULT_LASTNAME);
        user.setImageUrl(DEFAULT_IMAGEURL);
        user.setLangKey(DEFAULT_LANGKEY);

        when(dateTimeProvider.getNow()).thenReturn(Optional.of(LocalDateTime.now()));
        auditingHandler.setDateTimeProvider(dateTimeProvider);
    }

    @Test
    @Transactional
    void assertThatChangingTheLoginRevokesTheMcpGrantsOfTheOldLogin() {
        userRepository.saveAndFlush(user);
        String consents = "select count(*) from oauth2_authorization_consent where principal_name = ?";
        jdbcTemplate.update(
            "insert into oauth2_authorization_consent (registered_client_id, principal_name, authorities) values (?, ?, ?)",
            "client",
            DEFAULT_LOGIN,
            "SCOPE_jdl:read"
        );

        UserDTO sameLogin = new UserDTO(user);
        userService.updateUser(sameLogin);
        assertThat(jdbcTemplate.queryForObject(consents, Long.class, DEFAULT_LOGIN)).isEqualTo(1L);

        UserDTO renamed = new UserDTO(user);
        renamed.setLogin("janedoe");
        userService.updateUser(renamed);
        assertThat(jdbcTemplate.queryForObject(consents, Long.class, DEFAULT_LOGIN)).isZero();
    }

    @Test
    @Transactional
    void assertThatChangingTheLoginKeepsTheGenerationTasksOfTheUser() {
        userRepository.saveAndFlush(user);
        GenerationTask task = new GenerationTask();
        task.setId("task-of-johndoe");
        task.setUserLogin(DEFAULT_LOGIN);
        task.setTool("create_app");
        task.setStatus(GenerationTaskStatus.RUNNING);
        generationTaskRepository.saveAndFlush(task);

        UserDTO renamed = new UserDTO(user);
        renamed.setLogin("janedoe");
        userService.updateUser(renamed);
        generationTaskRepository.flush();

        assertThat(generationTaskRepository.findOneByIdAndUserLogin("task-of-johndoe", "janedoe")).isPresent();
        assertThat(generationTaskRepository.findOneByIdAndUserLogin("task-of-johndoe", DEFAULT_LOGIN)).isEmpty();
    }

    @Test
    @Transactional
    void assertThatDeletingTheUserDetachesTheirGenerationTasks() {
        userRepository.saveAndFlush(user);
        GenerationTask task = new GenerationTask();
        task.setId("task-of-deleted-johndoe");
        task.setUserLogin(DEFAULT_LOGIN);
        task.setTool("create_app");
        task.setStatus(GenerationTaskStatus.RUNNING);
        generationTaskRepository.saveAndFlush(task);

        userService.deleteUser(DEFAULT_LOGIN);
        generationTaskRepository.flush();

        // A new account that registers the same login does not own the task, and it does not count against its quota
        assertThat(generationTaskRepository.findOneByIdAndUserLogin("task-of-deleted-johndoe", DEFAULT_LOGIN)).isEmpty();
        assertThat(
            generationTaskRepository.countByUserLoginAndCreatedDateAfter(DEFAULT_LOGIN, Instant.now().minus(1, ChronoUnit.DAYS))
        ).isZero();
        assertThat(taskRowExists("task-of-deleted-johndoe")).isTrue();
    }

    @Test
    @Transactional
    void assertThatUserMustExistToResetPassword() {
        userRepository.saveAndFlush(user);
        Optional<User> maybeUser = userService.requestPasswordReset("invalid.login@localhost");
        assertThat(maybeUser).isNotPresent();

        maybeUser = userService.requestPasswordReset(user.getEmail());
        assertThat(maybeUser).isPresent();
        assertThat(maybeUser.orElse(null).getEmail()).isEqualTo(user.getEmail());
        assertThat(maybeUser.orElse(null).getResetDate()).isNotNull();
        assertThat(maybeUser.orElse(null).getResetKey()).isNotNull();
    }

    @Test
    @Transactional
    void assertThatOnlyActivatedUserCanRequestPasswordReset() {
        user.setActivated(false);
        userRepository.saveAndFlush(user);

        Optional<User> maybeUser = userService.requestPasswordReset(user.getLogin());
        assertThat(maybeUser).isNotPresent();
        userRepository.delete(user);
    }

    @Test
    @Transactional
    void assertThatResetKeyMustNotBeOlderThan24Hours() {
        Instant daysAgo = Instant.now().minus(25, ChronoUnit.HOURS);
        String resetKey = RandomUtil.generateResetKey();
        user.setActivated(true);
        user.setResetDate(daysAgo);
        user.setResetKey(resetKey);
        userRepository.saveAndFlush(user);

        Optional<User> maybeUser = userService.completePasswordReset("johndoe2", user.getResetKey());
        assertThat(maybeUser).isNotPresent();
        userRepository.delete(user);
    }

    @Test
    @Transactional
    void assertThatResetKeyMustBeValid() {
        Instant daysAgo = Instant.now().minus(25, ChronoUnit.HOURS);
        user.setActivated(true);
        user.setResetDate(daysAgo);
        user.setResetKey("1234");
        userRepository.saveAndFlush(user);

        Optional<User> maybeUser = userService.completePasswordReset("johndoe2", user.getResetKey());
        assertThat(maybeUser).isNotPresent();
        userRepository.delete(user);
    }

    @Test
    @Transactional
    void assertThatUserCanResetPassword() {
        String oldPassword = user.getPassword();
        Instant daysAgo = Instant.now().minus(2, ChronoUnit.HOURS);
        String resetKey = RandomUtil.generateResetKey();
        user.setActivated(true);
        user.setResetDate(daysAgo);
        user.setResetKey(resetKey);
        userRepository.saveAndFlush(user);

        Optional<User> maybeUser = userService.completePasswordReset("johndoe2", user.getResetKey());
        assertThat(maybeUser).isPresent();
        assertThat(maybeUser.orElse(null).getResetDate()).isNull();
        assertThat(maybeUser.orElse(null).getResetKey()).isNull();
        assertThat(maybeUser.orElse(null).getPassword()).isNotEqualTo(oldPassword);

        userRepository.delete(user);
    }

    @Test
    @Transactional
    void assertThatNotActivatedUsersWithNotNullActivationKeyCreatedBefore3DaysAreDeleted() {
        Instant now = Instant.now();
        when(dateTimeProvider.getNow()).thenReturn(Optional.of(now.minus(4, ChronoUnit.DAYS)));
        user.setActivated(false);
        user.setActivationKey(RandomStringUtils.random(20));
        User dbUser = userRepository.saveAndFlush(user);
        dbUser.setCreatedDate(now.minus(4, ChronoUnit.DAYS));
        userRepository.saveAndFlush(user);
        List<User> users = userRepository.findAllByActivatedIsFalseAndActivationKeyIsNotNullAndCreatedDateBefore(
            now.minus(3, ChronoUnit.DAYS)
        );
        assertThat(users).isNotEmpty();
        userService.removeNotActivatedUsers();
        users = userRepository.findAllByActivatedIsFalseAndActivationKeyIsNotNullAndCreatedDateBefore(now.minus(3, ChronoUnit.DAYS));
        assertThat(users).isEmpty();
    }

    @Test
    @Transactional
    void assertThatRemovingNotActivatedUsersDetachesTheirGenerationTasks() {
        Instant now = Instant.now();
        when(dateTimeProvider.getNow()).thenReturn(Optional.of(now.minus(4, ChronoUnit.DAYS)));
        user.setActivated(false);
        user.setActivationKey(RandomStringUtils.random(20));
        User dbUser = userRepository.saveAndFlush(user);
        dbUser.setCreatedDate(now.minus(4, ChronoUnit.DAYS));
        userRepository.saveAndFlush(user);
        GenerationTask task = new GenerationTask();
        task.setId("task-of-not-activated-johndoe");
        task.setUserLogin(DEFAULT_LOGIN);
        task.setTool("create_app");
        task.setStatus(GenerationTaskStatus.RUNNING);
        generationTaskRepository.saveAndFlush(task);

        userService.removeNotActivatedUsers();
        generationTaskRepository.flush();

        assertThat(generationTaskRepository.findOneByIdAndUserLogin("task-of-not-activated-johndoe", DEFAULT_LOGIN)).isEmpty();
        assertThat(taskRowExists("task-of-not-activated-johndoe")).isTrue();
    }

    @Test
    @Transactional
    void assertThatRegisteringTheLoginOfANotActivatedUserDoesNotInheritTheirGenerationTasks() {
        user.setActivated(false);
        userRepository.saveAndFlush(user);
        GenerationTask task = new GenerationTask();
        task.setId("task-of-replaced-johndoe");
        task.setUserLogin(DEFAULT_LOGIN);
        task.setTool("create_app");
        task.setStatus(GenerationTaskStatus.RUNNING);
        generationTaskRepository.saveAndFlush(task);

        UserDTO newUser = new UserDTO();
        newUser.setLogin(DEFAULT_LOGIN);
        newUser.setEmail("other-" + DEFAULT_EMAIL);
        newUser.setLangKey(DEFAULT_LANGKEY);
        userService.registerUser(newUser, "a-new-password");
        generationTaskRepository.flush();

        assertThat(generationTaskRepository.findOneByIdAndUserLogin("task-of-replaced-johndoe", DEFAULT_LOGIN)).isEmpty();
        assertThat(taskRowExists("task-of-replaced-johndoe")).isTrue();
    }

    @Test
    @Transactional
    void assertThatNotActivatedUsersWithNullActivationKeyCreatedBefore3DaysAreNotDeleted() {
        Instant now = Instant.now();
        when(dateTimeProvider.getNow()).thenReturn(Optional.of(now.minus(4, ChronoUnit.DAYS)));
        user.setActivated(false);
        User dbUser = userRepository.saveAndFlush(user);
        dbUser.setCreatedDate(now.minus(4, ChronoUnit.DAYS));
        userRepository.saveAndFlush(user);
        List<User> users = userRepository.findAllByActivatedIsFalseAndActivationKeyIsNotNullAndCreatedDateBefore(
            now.minus(3, ChronoUnit.DAYS)
        );
        assertThat(users).isEmpty();
        userService.removeNotActivatedUsers();
        Optional<User> maybeDbUser = userRepository.findById(dbUser.getId());
        assertThat(maybeDbUser).contains(dbUser);
    }

    @Test
    @Transactional
    void assertThatAnonymousUserIsNotGet() {
        user.setLogin(Constants.ANONYMOUS_USER);
        if (!userRepository.findOneByLogin(Constants.ANONYMOUS_USER).isPresent()) {
            userRepository.saveAndFlush(user);
        }
        final PageRequest pageable = PageRequest.of(0, (int) userRepository.count());
        final Page<UserDTO> allManagedUsers = userService.getAllManagedUsers(pageable);
        assertThat(
            allManagedUsers
                .getContent()
                .stream()
                .noneMatch(user -> Constants.ANONYMOUS_USER.equals(user.getLogin()))
        ).isTrue();
    }

    /** Whether the task's row is still in the database, read with JDBC rather than from the persistence context. */
    private boolean taskRowExists(String id) {
        Integer count = jdbcTemplate.queryForObject("select count(*) from generation_task where id = ?", Integer.class, id);
        return count != null && count == 1;
    }
}
