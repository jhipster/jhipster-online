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
package io.github.jhipster.online.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GenerationTaskTest {

    @Test
    void logSinceReturnsOnlyNewText() {
        GenerationTask task = new GenerationTask();
        task.appendLog("one\n");
        long offset = task.getLogLength();
        task.appendLog("two\n");

        assertThat(task.logSince(0)).isEqualTo("one\ntwo\n");
        assertThat(task.logSince(offset)).isEqualTo("two\n");
        assertThat(task.logSince(task.getLogLength())).isEmpty();
    }

    @Test
    void logKeepsItsTailAndOffsetsStayValid() {
        GenerationTask task = new GenerationTask();
        String block = "x".repeat(GenerationTask.LOG_MAX_LENGTH - 10);
        task.appendLog(block);
        long offset = task.getLogLength();
        task.appendLog("0123456789abcdefghij");

        assertThat(task.getLog()).hasSize(GenerationTask.LOG_MAX_LENGTH);
        assertThat(task.getLog()).endsWith("abcdefghij");
        assertThat(task.getLogLength()).isEqualTo(GenerationTask.LOG_MAX_LENGTH + 10L);
        assertThat(task.logSince(offset)).isEqualTo("0123456789abcdefghij");
        // Text dropped from the head is skipped, not returned twice
        assertThat(task.logSince(0)).hasSize(GenerationTask.LOG_MAX_LENGTH);
    }
}
