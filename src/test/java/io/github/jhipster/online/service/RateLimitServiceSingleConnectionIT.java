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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * A task reservation runs on one connection: with a pool of a single connection, reservations still complete, one
 * after the other, instead of each holding a connection while it waits for a second one.
 */
@IntegrationTest
@TestPropertySource(
    properties = {
        "spring.datasource.hikari.maximum-pool-size=1",
        "spring.datasource.hikari.minimum-idle=1",
        "spring.datasource.hikari.connection-timeout=5000",
        "application.mcp.rate-limits.enabled=true",
        "application.mcp.rate-limits.running-tasks=100",
        "application.mcp.rate-limits.tasks-per-hour=100",
        "application.mcp.rate-limits.tasks-per-day=100",
    }
)
class RateLimitServiceSingleConnectionIT {

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private GenerationTaskService generationTaskService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void deleteProbeTasks() {
        // The test connections do not auto-commit: the delete is committed in a transaction of its own
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status ->
            jdbcTemplate.update("delete from generation_task where tool = 'probe'")
        );
    }

    @Test
    void aReservationNeedsOnlyOneConnection() {
        String id = UUID.randomUUID().toString();

        rateLimitService.reserveTask("user", id, "probe");

        assertThat(generationTaskService.findForUser(id, "user")).isPresent();
    }

    @Test
    void concurrentReservationsDoNotExhaustThePool() throws Exception {
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<String> ids = new ArrayList<>();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                String id = UUID.randomUUID().toString();
                ids.add(id);
                futures.add(
                    pool.submit(() -> {
                        start.await();
                        return rateLimitService.reserveTask("user", id, "probe");
                    })
                );
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(ids).allSatisfy(id -> assertThat(generationTaskService.findForUser(id, "user")).isPresent());
    }
}
