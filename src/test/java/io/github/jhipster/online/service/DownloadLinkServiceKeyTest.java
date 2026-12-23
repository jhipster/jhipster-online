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

import io.github.jhipster.online.config.ApplicationProperties;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tech.jhipster.config.JHipsterConstants;

class DownloadLinkServiceKeyTest {

    @Test
    void refusesToStartInProductionWithGenerationOnAndNoKey() {
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        properties.setGenerationEnabled(true);

        assertThatThrownBy(() -> DownloadLinkService.key(properties, environment(JHipsterConstants.SPRING_PROFILE_PRODUCTION)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("MCP_DOWNLOAD_KEY")
            .hasMessageContaining("openssl rand");
    }

    @Test
    void refusesABlankKeyInProductionWithGenerationOn() {
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        properties.setGenerationEnabled(true);
        properties.setDownloadKey(" ");

        assertThatThrownBy(() ->
            DownloadLinkService.key(properties, environment(JHipsterConstants.SPRING_PROFILE_PRODUCTION))
        ).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void usesTheConfiguredKeyInProduction() {
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        properties.setGenerationEnabled(true);
        properties.setDownloadKey("a-shared-secret");

        assertThat(DownloadLinkService.key(properties, environment(JHipsterConstants.SPRING_PROFILE_PRODUCTION))).isEqualTo(
            "a-shared-secret".getBytes(StandardCharsets.UTF_8)
        );
    }

    @Test
    void startsInProductionWithoutAKeyWhileGenerationIsOff() {
        assertThat(
            DownloadLinkService.key(new ApplicationProperties.Mcp(), environment(JHipsterConstants.SPRING_PROFILE_PRODUCTION))
        ).hasSize(32);
    }

    @Test
    void makesAKeyOutsideProduction() {
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        properties.setGenerationEnabled(true);

        assertThat(DownloadLinkService.key(properties, environment(JHipsterConstants.SPRING_PROFILE_DEVELOPMENT))).hasSize(32);
    }

    private static MockEnvironment environment(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }
}
