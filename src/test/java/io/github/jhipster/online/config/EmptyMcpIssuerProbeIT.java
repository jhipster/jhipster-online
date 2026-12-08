package io.github.jhipster.online.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import io.github.jhipster.online.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Reviewer probe: app.yaml declares MCP_ISSUER with no value and deploy.yml does not fill it in. */
@AutoConfigureMockMvc
@IntegrationTest
@TestPropertySource(properties = { "application.mcp.issuer=${MCP_ISSUER_PROBE:}" })
class EmptyMcpIssuerProbeIT {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void startsAndServesMetadata() throws Exception {
        var r = mockMvc.perform(get("/.well-known/oauth-protected-resource/mcp")).andReturn().getResponse();
        System.out.println("PROBE empty issuer PRM -> " + r.getStatus() + " " + r.getContentAsString());
        var a = mockMvc.perform(get("/.well-known/oauth-authorization-server")).andReturn().getResponse();
        System.out.println("PROBE empty issuer ASM -> " + a.getStatus() + " " + a.getContentAsString());
        var w = mockMvc.perform(get("/api/authenticate")).andReturn().getResponse();
        System.out.println("PROBE empty issuer website -> " + w.getStatus());
    }
}
