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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class LogsServiceTest {

    @Test
    void aStatusThatCannotBeStoredDoesNotFailTheRun() {
        GenerationTaskService tasks = mock(GenerationTaskService.class);
        doThrow(new IllegalStateException("id too long")).when(tasks).markSucceeded(anyString(), any());
        LogsService logsService = new LogsService(tasks);

        assertThatCode(() -> logsService.addLog("some-id", LogsService.GENERATION_FINISHED)).doesNotThrowAnyException();
        verify(tasks).appendLog("some-id", LogsService.GENERATION_FINISHED);
    }

    @Test
    void aLogThatCannotBeStoredDoesNotFailTheRun() {
        GenerationTaskService tasks = mock(GenerationTaskService.class);
        doThrow(new IllegalStateException("id too long")).when(tasks).appendLog(anyString(), anyString());
        LogsService logsService = new LogsService(tasks);

        assertThatCode(() -> logsService.addLog("some-id", "a line")).doesNotThrowAnyException();
    }
}
