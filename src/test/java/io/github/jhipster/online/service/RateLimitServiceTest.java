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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.service.RateLimitService.RateLimitExceededException;
import org.junit.jupiter.api.Test;

class RateLimitServiceTest {

    @Test
    void requestsPerMinute() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getMcp().getRateLimits().setMcpRequestsPerMinute(3);
        RateLimitService service = new RateLimitService(properties, mock(GenerationTaskService.class), null, null);
        for (int i = 0; i < 3; i++) {
            service.consumeMcpRequest("alice");
        }
        assertThatThrownBy(() -> service.consumeMcpRequest("alice"))
            .isInstanceOf(RateLimitExceededException.class)
            .satisfies(e -> assertThat(((RateLimitExceededException) e).getRetryAfterSeconds()).isBetween(1L, 60L));
        // Another user has a bucket of their own.
        service.consumeMcpRequest("bob");
    }

    @Test
    void disabled() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getMcp().getRateLimits().setEnabled(false);
        properties.getMcp().getRateLimits().setMcpRequestsPerMinute(1);
        RateLimitService service = new RateLimitService(properties, mock(GenerationTaskService.class), null, null);
        for (int i = 0; i < 5; i++) {
            service.consumeMcpRequest("alice");
        }
    }

    @Test
    void taskQuotas() {
        ApplicationProperties properties = new ApplicationProperties();
        GenerationTaskService tasks = mock(GenerationTaskService.class);
        RateLimitService service = new RateLimitService(properties, tasks, null, null);

        when(tasks.countActiveTasks("alice")).thenReturn(0L);
        when(tasks.countTasksSince(eq("alice"), any())).thenReturn(0L);
        service.checkNewTask("alice");

        when(tasks.countActiveTasks("alice")).thenReturn(1L);
        assertThatThrownBy(() -> service.checkNewTask("alice"))
            .isInstanceOf(RateLimitExceededException.class)
            .hasMessageContaining("running");

        when(tasks.countActiveTasks("alice")).thenReturn(0L);
        when(tasks.countTasksSince(eq("alice"), any())).thenReturn(10L);
        assertThatThrownBy(() -> service.checkNewTask("alice"))
            .isInstanceOf(RateLimitExceededException.class)
            .hasMessageContaining("per hour");
    }
}
