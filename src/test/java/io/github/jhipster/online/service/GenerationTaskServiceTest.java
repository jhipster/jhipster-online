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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import io.github.jhipster.online.repository.GenerationTaskRepository;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class GenerationTaskServiceTest {

    @Test
    void aFailedCompletionWriteIsRetriedWithItsStatusAndResult() {
        GenerationTask task = new GenerationTask();
        task.setId("task-1");
        task.setTool("create_app");
        task.setStatus(GenerationTaskStatus.RUNNING);
        GenerationTaskRepository repository = mock(GenerationTaskRepository.class);
        when(repository.findById("task-1")).thenReturn(Optional.of(task));
        AtomicBoolean storageDown = new AtomicBoolean(true);
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> {
            if (storageDown.get()) {
                throw new DataAccessResourceFailureException("storage down");
            }
            return invocation.getArgument(0);
        });
        GenerationTaskService service = new GenerationTaskService(repository, transactionManager(), new ApplicationProperties());

        service.appendLog("task-1", LogsService.GENERATION_FINISHED);
        // The rejected write leaves the entity as the failed transaction changed it: start again from the stored state
        assertThatThrownBy(() -> service.markSucceeded("task-1", Map.of("downloadUrl", "https://example.org/d"))).isInstanceOf(
            DataAccessResourceFailureException.class
        );
        task.setStatus(GenerationTaskStatus.RUNNING);
        task.setResult(null);
        task.setLog(null);
        task.setLogLength(0);

        storageDown.set(false);
        service.flushAll();

        assertThat(task.getStatus()).isEqualTo(GenerationTaskStatus.SUCCEEDED);
        assertThat(task.getFinishedDate()).isNotNull();
        assertThat(task.getResult()).contains("https://example.org/d");
        assertThat(task.getLog()).isEqualTo(LogsService.GENERATION_FINISHED + "\n");
    }

    @Test
    void aSuccessOutlivesAnOutageLongerThanTheLogRetries() {
        GenerationTask task = new GenerationTask();
        task.setId("task-2");
        task.setTool("apply_jdl_to_repo");
        task.setStatus(GenerationTaskStatus.RUNNING);
        GenerationTaskRepository repository = mock(GenerationTaskRepository.class);
        when(repository.findById("task-2")).thenReturn(Optional.of(task));
        AtomicBoolean storageDown = new AtomicBoolean(true);
        when(repository.saveAndFlush(any())).thenAnswer(invocation -> {
            if (storageDown.get()) {
                throw new DataAccessResourceFailureException("storage down");
            }
            return invocation.getArgument(0);
        });
        GenerationTaskService service = new GenerationTaskService(repository, transactionManager(), new ApplicationProperties());

        service.appendLog("task-2", "Pull request opened");
        assertThatThrownBy(() -> service.markSucceeded("task-2", Map.of("pullRequestUrl", "https://github.com/o/r/pull/7"))).isInstanceOf(
            DataAccessResourceFailureException.class
        );
        // Longer than the log retries: the log lines are dropped, the success is not
        for (int i = 0; i < GenerationTaskService.MAX_FLUSH_FAILURES * 3; i++) {
            service.flushAll();
        }
        task.setStatus(GenerationTaskStatus.RUNNING);
        task.setResult(null);
        task.setLog(null);
        task.setLogLength(0);

        storageDown.set(false);
        service.flushAll();

        assertThat(task.getStatus()).isEqualTo(GenerationTaskStatus.SUCCEEDED);
        assertThat(task.getResult()).contains("https://github.com/o/r/pull/7");
        // Written once: nothing is left to retry
        service.flushAll();
        org.mockito.Mockito.verify(
            repository,
            org.mockito.Mockito.times(1 + GenerationTaskService.MAX_FLUSH_FAILURES * 3 + 1)
        ).saveAndFlush(any());
    }

    @Test
    void aTaskCountsAsLeftBehindOnlyAfterItsQueueWaitAndTimeout() {
        ApplicationProperties.JhipsterCmd cmd = new ApplicationProperties().getJhipsterCmd();
        assertThat(GenerationTaskService.staleAfter(cmd)).isEqualTo(GenerationTaskService.STALE_AFTER);

        cmd.setTimeout(7200);
        assertThat(GenerationTaskService.staleAfter(cmd)).isEqualTo(
            Duration.ofSeconds(7200L + cmd.getQueueTimeout()).plus(GenerationTaskService.STALE_MARGIN)
        );
    }

    private static PlatformTransactionManager transactionManager() {
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        return transactionManager;
    }
}
