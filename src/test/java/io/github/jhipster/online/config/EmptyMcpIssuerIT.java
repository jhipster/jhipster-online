package io.github.jhipster.online.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.jhipster.online.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** app.yaml declares MCP_ISSUER with no value, and deploy.yml does not fill it in: the issuer keeps its default. */
@AutoConfigureMockMvc
@IntegrationTest
@TestPropertySource(properties = { "application.mcp.issuer=${MCP_ISSUER_PROBE:}" })
class EmptyMcpIssuerIT {

    @Autowired
    private MockMvc mockMvc;

    /** MCP_ISSUER set to nothing keeps the default issuer instead of breaking the startup. */
    @Test
    void emptyIssuerKeepsTheDefault() throws Exception {
        mockMvc
            .perform(get("/.well-known/oauth-protected-resource/mcp"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resource").value("http://localhost:8080/mcp"))
            .andExpect(jsonPath("$.authorization_servers[0]").value("http://localhost:8080"));
        mockMvc
            .perform(get("/.well-known/oauth-authorization-server"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.issuer").value("http://localhost:8080"));
    }
}
