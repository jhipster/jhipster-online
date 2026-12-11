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
package io.github.jhipster.online.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.jhipster.online.service.GeneratorQueue;
import io.github.jhipster.online.service.GeneratorService;
import io.github.jhipster.online.service.GithubService;
import io.github.jhipster.online.service.GitlabService;
import io.github.jhipster.online.service.LogsService;
import io.github.jhipster.online.service.UserService;
import java.io.IOException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class GeneratorResourceTest {

    private GeneratorService generatorService;

    private GeneratorResource resource;

    @BeforeEach
    void setUp() {
        generatorService = mock(GeneratorService.class);
        resource = new GeneratorResource(
            generatorService,
            mock(GithubService.class),
            mock(GitlabService.class),
            mock(UserService.class),
            mock(LogsService.class)
        );
    }

    @Test
    void downloadAnswers503WithRetryAfterWhenNoGeneratorIsFree() throws IOException {
        when(generatorService.generateZippedApplication(anyString(), any())).thenThrow(
            new GeneratorQueue.GeneratorBusyException("Timed out waiting for a free generator, please retry later")
        );

        ResponseEntity<byte[]> response = resource.downloadApplication("{\"generator-jhipster\":{}}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo(GeneratorResource.RETRY_AFTER_SECONDS);
    }

    @Test
    void downloadAnswers500WhenTheGenerationFails() throws IOException {
        when(generatorService.generateZippedApplication(anyString(), any())).thenThrow(new IOException("generator failed"));

        ResponseEntity<byte[]> response = resource.downloadApplication("{\"generator-jhipster\":{}}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
