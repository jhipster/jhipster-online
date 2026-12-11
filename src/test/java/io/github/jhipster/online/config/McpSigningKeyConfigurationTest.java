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
package io.github.jhipster.online.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.RSAKey;
import io.github.jhipster.online.security.mcp.McpSigningKeys;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tech.jhipster.config.JHipsterConstants;

class McpSigningKeyConfigurationTest {

    @Test
    void refusesToStartInProductionWithoutAKey() {
        MockEnvironment environment = environment(JHipsterConstants.SPRING_PROFILE_PRODUCTION, "gcp");

        assertThatThrownBy(() -> McpSecurityConfiguration.signingKey(new ApplicationProperties.Mcp(), environment))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("MCP_SIGNING_KEY")
            .hasMessageContaining("openssl genpkey");
    }

    @Test
    void refusesABlankKeyInProduction() {
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        properties.setSigningKey("  ");

        assertThatThrownBy(() ->
            McpSecurityConfiguration.signingKey(properties, environment(JHipsterConstants.SPRING_PROFILE_PRODUCTION))
        ).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void usesTheConfiguredKeyInProduction() throws Exception {
        RSAKey generated = McpSigningKeys.generate();
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        properties.setSigningKey(pem(generated));

        RSAKey key = McpSecurityConfiguration.signingKey(properties, environment(JHipsterConstants.SPRING_PROFILE_PRODUCTION));

        assertThat(key.toRSAPublicKey()).isEqualTo(generated.toRSAPublicKey());
    }

    @Test
    void generatesAKeyOutsideProduction() {
        RSAKey key = McpSecurityConfiguration.signingKey(
            new ApplicationProperties.Mcp(),
            environment(JHipsterConstants.SPRING_PROFILE_DEVELOPMENT)
        );

        assertThat(key.isPrivate()).isTrue();
    }

    private static MockEnvironment environment(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    private static String pem(RSAKey key) throws Exception {
        String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.toRSAPrivateKey().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
    }
}
