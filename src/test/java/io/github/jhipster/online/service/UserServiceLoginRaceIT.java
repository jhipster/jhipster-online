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
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.GenerationTaskRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.service.dto.UserDTO;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A login change or an account deletion while a generation task is being reserved for the same user: the user's row
 * lock orders them, so the task never stays under a login that no longer belongs to its owner.
 * Not transactional, so that each side commits as in production.
 */
@IntegrationTest
class UserServiceLoginRaceIT {

    private static final String OLD_LOGIN = "race-old";

    private static final String NEW_LOGIN = "race-new";

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private GenerationTaskService generationTaskService;

    @Autowired
    private GenerationTaskRepository generationTaskRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final String taskId = UUID.randomUUID().toString();

    private User user;

    @BeforeEach
    void createUser() {
        user = new User();
        user.setLogin(OLD_LOGIN);
        user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        user.setActivated(true);
        user.setEmail("race@localhost");
        user.setLangKey("en");
        user = userRepository.saveAndFlush(user);
    }

    @AfterEach
    void cleanUp() {
        generationTaskRepository.deleteById(taskId);
        userRepository.findOneByLogin(OLD_LOGIN).ifPresent(userRepository::delete);
        userRepository.findOneByLogin(NEW_LOGIN).ifPresent(userRepository::delete);
    }

    @Test
    void aTaskReservedDuringALoginChangeFollowsTheUser() throws Exception {
        UserDTO renamed = new UserDTO(user);
        renamed.setLogin(NEW_LOGIN);
        reserveTaskWhile(() -> userService.updateUser(renamed));

        assertThat(generationTaskRepository.findOneByIdAndUserLogin(taskId, NEW_LOGIN)).isPresent();
        assertThat(generationTaskRepository.findOneByIdAndUserLogin(taskId, OLD_LOGIN)).isEmpty();
    }

    @Test
    void aTaskReservedDuringADeletionIsNotLeftToTheLogin() throws Exception {
        reserveTaskWhile(() -> userService.deleteUser(OLD_LOGIN));

        assertThat(userRepository.findOneByLogin(OLD_LOGIN)).isEmpty();
        assertThat(generationTaskRepository.findOneByIdAndUserLogin(taskId, OLD_LOGIN)).isEmpty();
    }

    /**
     * Holds the user's row lock as {@code RateLimitService.reserveTask} does, starts {@code change} while it is held,
     * and creates the task (committed on its own, as there) before releasing the lock.
     */
    private void reserveTaskWhile(Runnable change) throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        ExecutorService reserving = Executors.newSingleThreadExecutor();
        try {
            Future<?> reservation = reserving.submit(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    assertThat(userRepository.findOneForUpdateByLogin(OLD_LOGIN)).isPresent();
                    locked.countDown();
                    try {
                        // Long enough for the change to run as far as it can without the lock
                        Thread.sleep(1500);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    generationTaskService.create(taskId, OLD_LOGIN, "create_app");
                })
            );
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
            change.run();
            reservation.get(30, TimeUnit.SECONDS);
        } finally {
            reserving.shutdownNow();
        }
    }
}
