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

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;
import tech.jhipster.config.JHipsterConstants;

class McpIssuerConfigurationTest {

    @Test
    void refusesThePlaceholderInProduction() {
        assertThatThrownBy(() -> McpSecurityConfiguration.issuer(mcp("http://my-server-url-to-change"), production()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("MCP_ISSUER");
    }

    @Test
    void refusesAnIssuerThatIsNotAnAbsoluteHttpUrlInProduction() {
        assertThatThrownBy(() -> McpSecurityConfiguration.issuer(mcp("start.jhipster.tech"), production())).isInstanceOf(
            IllegalStateException.class
        );
        assertThatThrownBy(() -> McpSecurityConfiguration.issuer(mcp("ftp://start.jhipster.tech"), production())).isInstanceOf(
            IllegalStateException.class
        );
    }

    @Test
    void refusesAnEmptyIssuerInProduction() {
        // MCP_ISSUER="" resolves the placeholder in application-prod.yml to blank: the development default must not stay
        assertThatThrownBy(() -> McpSecurityConfiguration.issuer(mcp(""), production()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("MCP_ISSUER")
            .hasMessageContaining("empty");
        assertThatThrownBy(() -> McpSecurityConfiguration.issuer(mcp("  "), production())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> McpSecurityConfiguration.issuer(new ApplicationProperties.Mcp(), production())).isInstanceOf(
            IllegalStateException.class
        );
    }

    @Test
    void refusesMcpIssuerSetToAnEmptyStringInProduction() {
        // As in application-prod.yml: an empty MCP_ISSUER wins over the jhipster.mail.base-url fallback
        MockEnvironment environment = production();
        environment.setProperty("MCP_ISSUER", "");
        environment.setProperty("jhipster.mail.base-url", "https://start.jhipster.tech");
        environment.setProperty("application.mcp.issuer", "${MCP_ISSUER:${jhipster.mail.base-url}}");
        ApplicationProperties properties = Binder.get(environment).bindOrCreate("application", ApplicationProperties.class);

        assertThat(properties.getMcp().getIssuer()).isEqualTo("http://localhost:8080");
        assertThatThrownBy(() -> McpSecurityConfiguration.issuer(properties.getMcp(), environment))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("MCP_ISSUER");
    }

    @Test
    void usesTheConfiguredIssuerInProduction() {
        assertThat(McpSecurityConfiguration.issuer(mcp("https://start.jhipster.tech/"), production())).isEqualTo(
            "https://start.jhipster.tech"
        );
    }

    @Test
    void acceptsTheDefaultOutsideProduction() {
        MockEnvironment development = new MockEnvironment();
        development.setActiveProfiles(JHipsterConstants.SPRING_PROFILE_DEVELOPMENT);

        assertThat(McpSecurityConfiguration.issuer(new ApplicationProperties.Mcp(), development)).isEqualTo("http://localhost:8080");
    }

    private static ApplicationProperties.Mcp mcp(String issuer) {
        ApplicationProperties.Mcp properties = new ApplicationProperties.Mcp();
        properties.setIssuer(issuer);
        return properties;
    }

    private static MockEnvironment production() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(JHipsterConstants.SPRING_PROFILE_PRODUCTION);
        return environment;
    }

    @Test
    void theIssuerOriginLeavesOutTheDefaultPort() {
        ApplicationProperties.Mcp mcp = new ApplicationProperties.Mcp();
        mcp.setIssuer("https://App.Example:443/online");
        assertThat(mcp.mcpAllowedOrigins()).containsExactly("https://app.example");
        mcp.setIssuer("http://app.example:80");
        assertThat(mcp.mcpAllowedOrigins()).containsExactly("http://app.example");
        mcp.setIssuer("https://app.example:8443");
        assertThat(mcp.mcpAllowedOrigins()).containsExactly("https://app.example:8443");
        mcp.setIssuer("http://[::1]:8080");
        assertThat(mcp.mcpAllowedOrigins()).containsExactly("http://[::1]:8080");
    }
}
