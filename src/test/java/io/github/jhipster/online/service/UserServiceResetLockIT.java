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
import io.github.jhipster.online.repository.UserRepository;
import java.time.Instant;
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
 * A password reset locks only the account it resets: with the reset key indexed, InnoDB does not lock the other rows of
 * {@code jhi_user} it would otherwise scan. Not transactional, so that each side holds its own transaction.
 */
@IntegrationTest
class UserServiceResetLockIT {

    private static final String RESETTING = "reset-lock-a";

    private static final String OTHER = "reset-lock-b";

    private static final String RESET_KEY = "resetlockkey00000001";

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void createUsers() {
        User resetting = user(RESETTING);
        resetting.setResetKey(RESET_KEY);
        resetting.setResetDate(Instant.now());
        userRepository.saveAndFlush(resetting);
        userRepository.saveAndFlush(user(OTHER));
    }

    @AfterEach
    void cleanUp() {
        userRepository.findOneByLogin(RESETTING).ifPresent(userRepository::delete);
        userRepository.findOneByLogin(OTHER).ifPresent(userRepository::delete);
    }

    private static User user(String login) {
        User user = new User();
        user.setLogin(login);
        user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        user.setActivated(true);
        user.setEmail(login + "@localhost");
        user.setLangKey("en");
        return user;
    }

    @Test
    void aPasswordResetDoesNotLockOtherAccounts() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            // Holds the lock that completePasswordReset takes, as long as a reset would until it commits
            Future<?> reset = executor.submit(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    assertThat(userRepository.findOneForUpdateByResetKey(RESET_KEY)).isPresent();
                    locked.countDown();
                    try {
                        // A hold that expired would let the reset commit before the other lock is tried
                        assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                })
            );
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

            // Another account's row lock, as a grant, a revocation or a password change takes it
            Future<Boolean> other = executor.submit(() ->
                new TransactionTemplate(transactionManager).execute(status -> userRepository.findOneForUpdateByLogin(OTHER).isPresent())
            );
            assertThat(other.get(5, TimeUnit.SECONDS)).isTrue();

            release.countDown();
            reset.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}
