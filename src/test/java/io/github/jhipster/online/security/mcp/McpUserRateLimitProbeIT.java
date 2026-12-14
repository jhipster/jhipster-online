package io.github.jhipster.online.security.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.service.McpAuthorizationService;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The per-user /mcp rate limit. */
@AutoConfigureMockMvc
@IntegrationTest
@org.springframework.test.context.TestPropertySource(
    properties = {
        "application.mcp.rate-limits.enabled=true",
        "application.mcp.rate-limits.mcp-requests-per-minute=2",
        "application.mcp.rate-limits.authorization-requests-per-minute=1000",
    }
)
class McpUserRateLimitProbeIT {

    private static final String RESOURCE = "http://localhost/mcp";
    private static final String REDIRECT_URI = "http://127.0.0.1:9999/callback";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private McpAuthorizationService mcpAuthorizationService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @AfterEach
    void cleanUp() {
        mcpAuthorizationService.revokeAll("user");
    }

    @Test
    void mcpRequestsAreLimitedPerUser() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read", "user", "user");
        java.util.List<Integer> statuses = new java.util.ArrayList<>();
        String retryAfter = null;
        for (int i = 0; i < 4; i++) {
            var response = mockMvc
                .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
                .andReturn()
                .getResponse();
            statuses.add(response.getStatus());
            retryAfter = response.getHeader("Retry-After");
        }
        assertThat(statuses.get(0)).isEqualTo(200);
        assertThat(statuses.get(1)).isEqualTo(200);
        assertThat(statuses.get(3)).isEqualTo(429);
        assertThat(retryAfter).isNotBlank();

        // The limit is the user's own: another user still gets through
        createUser("probe-other-user", true);
        try {
            Tokens otherTokens = authorize(clientId, "jdl:read", "probe-other-user", "probe-pw");
            mockMvc
                .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + otherTokens.accessToken()))
                .andExpect(status().isOk());
        } finally {
            mcpAuthorizationService.revokeAll("probe-other-user");
            userRepository.findOneByLogin("probe-other-user").ifPresent(userRepository::delete);
        }
    }

    // --- helpers ---

    private void createUser(String login, boolean activated) {
        User user = new User();
        user.setLogin(login);
        user.setPassword(passwordEncoder.encode("probe-pw"));
        user.setEmail(login + "@example.com");
        user.setActivated(activated);
        user.setLangKey("en");
        userRepository.saveAndFlush(user);
    }

    private JsonNode register(String scope, String name) throws Exception {
        String body =
            "{\"client_name\":" +
            JSON.writeValueAsString(name) +
            ",\"redirect_uris\":[\"" +
            REDIRECT_URI +
            "\"],\"token_endpoint_auth_method\":\"none\",\"grant_types\":[\"authorization_code\",\"refresh_token\"],\"response_types\":[\"code\"]" +
            (scope != null ? ",\"scope\":\"" + scope + "\"" : "") +
            "}";
        MvcResult result = mockMvc
            .perform(post("/oauth2/register").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    private MockHttpSession login(String username, String password) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc
            .perform(post("/login").session(session).with(csrf()).param("username", username).param("password", password))
            .andExpect(status().is3xxRedirection());
        return session;
    }

    private MockHttpServletRequestBuilder authorizeRequest(String clientId, String scope, Pkce pkce) {
        return get("/oauth2/authorize")
            .queryParam("response_type", "code")
            .queryParam("client_id", clientId)
            .queryParam("redirect_uri", REDIRECT_URI)
            .queryParam("scope", scope)
            .queryParam("state", "client-state")
            .queryParam("code_challenge", pkce.challenge())
            .queryParam("code_challenge_method", "S256")
            .queryParam("resource", RESOURCE);
    }

    private String consentState(String clientId, String scope, Pkce pkce, MockHttpSession session) throws Exception {
        MvcResult result = mockMvc
            .perform(authorizeRequest(clientId, scope, pkce).session(session))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents consent = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        assertThat(consent.getPath()).isEqualTo("/oauth2/consent");
        return decode(consent.getQueryParams().getFirst("state"));
    }

    private String authorizationCode(String clientId, String scope, Pkce pkce, MockHttpSession session) throws Exception {
        String state = consentState(clientId, scope, pkce, session);
        var consent = post("/oauth2/authorize").session(session).param("client_id", clientId).param("state", state);
        for (String s : scope.split(" ")) {
            consent.param("scope", s);
        }
        MvcResult result = mockMvc.perform(consent).andExpect(status().is3xxRedirection()).andReturn();
        UriComponents redirect = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        return decode(redirect.getQueryParams().getFirst("code"));
    }

    private Tokens authorize(String clientId, String scope, String username, String password) throws Exception {
        Pkce pkce = Pkce.create();
        String code = authorizationCode(clientId, scope, pkce, login(username, password));
        MvcResult result = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("redirect_uri", REDIRECT_URI)
                    .param("client_id", clientId)
                    .param("code_verifier", pkce.verifier())
            )
            .andExpect(status().isOk())
            .andReturn();
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        return new Tokens(body.get("access_token").asString(), body.get("refresh_token").asString());
    }

    private static String decode(String value) {
        return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private record Tokens(String accessToken, String refreshToken) {}

    private record Pkce(String verifier, String challenge) {
        static Pkce create() throws Exception {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return new Pkce(verifier, Base64.getUrlEncoder().withoutPadding().encodeToString(digest));
        }
    }
}
