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

/**
 * Attempts to break the MCP authorization server. Each test asserts the secure or specified behavior.
 */
@AutoConfigureMockMvc
@IntegrationTest
class McpSecurityProbeIT {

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

    @Autowired
    private org.springframework.cache.CacheManager cacheManager;

    @AfterEach
    void cleanUp() {
        mcpAuthorizationService.revokeAll("user");
        mcpAuthorizationService.revokeAll("probe-active");
        userRepository.findOneByLogin("probe-inactive").ifPresent(userRepository::delete);
        userRepository.findOneByLogin("probe-active").ifPresent(userRepository::delete);
        mcpAuthorizationService.revokeAll("probe-in-use");
        userRepository.findOneByLogin("probe-in-use").ifPresent(userRepository::delete);
    }

    @Test
    void missingCodeVerifierIsRefused() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        String code = authorizationCode(clientId, "jdl:read", Pkce.create(), login("user", "user"));
        // A public client authenticates with its code_verifier: without one, the token request has no client
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("redirect_uri", REDIRECT_URI)
                    .param("client_id", clientId)
            )
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error").value("invalid_client"));
        mockMvc
            .perform(
                post("/oauth2/token")
                    .accept(MediaType.APPLICATION_JSON)
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("redirect_uri", REDIRECT_URI)
                    .param("client_id", clientId)
            )
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error").value("invalid_client"));
    }

    @Test
    void unregisteredRedirectUriIsNeverFollowed() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        MockHttpSession session = login("user", "user");
        for (String evil : new String[] {
            "https://evil.example/cb",
            "http://127.0.0.1:9999/callback/../evil",
            "http://127.0.0.1:1/callback",
        }) {
            MvcResult result = mockMvc
                .perform(
                    get("/oauth2/authorize")
                        .session(session)
                        .queryParam("response_type", "code")
                        .queryParam("client_id", clientId)
                        .queryParam("redirect_uri", evil)
                        .queryParam("scope", "jdl:read")
                        .queryParam("state", "x")
                        .queryParam("code_challenge", Pkce.create().challenge())
                        .queryParam("code_challenge_method", "S256")
                )
                .andReturn();
            String location = result.getResponse().getHeader(HttpHeaders.LOCATION);
            assertThat(location == null || !location.startsWith(evil))
                .as("redirect to " + location)
                .isTrue();
        }
        // Unknown client with a redirect URI: no redirect either.
        MvcResult result = mockMvc
            .perform(
                get("/oauth2/authorize")
                    .session(session)
                    .queryParam("response_type", "code")
                    .queryParam("client_id", "no-such-client")
                    .queryParam("redirect_uri", "https://evil.example/cb")
                    .queryParam("scope", "jdl:read")
            )
            .andReturn();
        String location = result.getResponse().getHeader(HttpHeaders.LOCATION);
        assertThat(location == null || !location.contains("evil.example"))
            .as("redirect to " + location)
            .isTrue();
    }

    @Test
    void scopeOutsideRegistrationIsRefused() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        MvcResult result = mockMvc
            .perform(authorizeRequest(clientId, "jdl:read jdl:write", Pkce.create()).session(login("user", "user")))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        String location = result.getResponse().getRedirectedUrl();
        assertThat(location).startsWith(REDIRECT_URI).contains("error=invalid_scope");
    }

    @Test
    void refreshCannotEscalateScope() throws Exception {
        String clientId = register("jdl:read jdl:write", "Probe").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read", "user", "user");
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
                    .param("scope", "jdl:read jdl:write")
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_scope"));
    }

    @Test
    void refreshWithAnotherClientIdIsRefused() throws Exception {
        String clientA = register("jdl:read", "A").get("client_id").asString();
        String clientB = register("jdl:read", "B").get("client_id").asString();
        Tokens tokens = authorize(clientA, "jdl:read", "user", "user");
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientB)
            )
            .andExpect(status().isBadRequest());
    }

    @Test
    void clientNameIsEscapedOnTheConsentPage() throws Exception {
        String clientId = register("jdl:read", "<script>alert(1)</script><img src=x onerror=alert(2)>").get("client_id").asString();
        MockHttpSession session = login("user", "user");
        MvcResult result = mockMvc
            .perform(authorizeRequest(clientId, "jdl:read", Pkce.create()).session(session))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents consent = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        MvcResult page = mockMvc
            .perform(
                get("/oauth2/consent")
                    .session(session)
                    .param("client_id", decode(consent.getQueryParams().getFirst("client_id")))
                    .param("scope", decode(consent.getQueryParams().getFirst("scope")))
                    .param("state", decode(consent.getQueryParams().getFirst("state")))
            )
            .andExpect(status().isOk())
            .andReturn();
        String body = page.getResponse().getContentAsString();
        assertThat(body).doesNotContain("<script>alert(1)").doesNotContain("<img src=x").contains("&lt;script&gt;");
        assertThat(page.getResponse().getHeader("Content-Security-Policy")).contains("default-src 'self'");
        assertThat(page.getResponse().getHeader("X-Frame-Options")).isEqualTo("DENY");
    }

    @Test
    void denyForgetsEarlierConsent() throws Exception {
        String clientId = register("jdl:read jdl:write", "Probe").get("client_id").asString();
        MockHttpSession session = login("user", "user");
        authorizationCode(clientId, "jdl:read", Pkce.create(), session);

        // Second time with the same scope: the consent covers it, so no consent page
        MvcResult again = mockMvc
            .perform(authorizeRequest(clientId, "jdl:read", Pkce.create()).session(session))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        assertThat(again.getResponse().getRedirectedUrl()).doesNotContain("/oauth2/consent").contains("code=");

        // Ask for more, deny
        String state = consentState(clientId, "jdl:read jdl:write", Pkce.create(), session);
        mockMvc
            .perform(
                post("/oauth2/authorize")
                    .session(session)
                    .param("client_id", clientId)
                    .param("state", state)
                    .param("consent_action", "deny")
            )
            .andExpect(status().is3xxRedirection());

        // After deny, jdl:read must need consent again (the claim in configureConsent)
        MvcResult afterDeny = mockMvc
            .perform(authorizeRequest(clientId, "jdl:read", Pkce.create()).session(session))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        assertThat(afterDeny.getResponse().getRedirectedUrl()).contains("/oauth2/consent");
    }

    @Test
    void approveWithNoScopeTickedGrantsNothing() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        MockHttpSession session = login("user", "user");
        String state = consentState(clientId, "jdl:read", Pkce.create(), session);
        MvcResult result = mockMvc
            .perform(post("/oauth2/authorize").session(session).param("client_id", clientId).param("state", state))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        assertThat(result.getResponse().getRedirectedUrl()).contains("error=access_denied");
    }

    @Test
    void consentForAnotherUsersStateIsRefused() throws Exception {
        createUser("probe-active", true);
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        MockHttpSession victim = login("user", "user");
        String state = consentState(clientId, "jdl:read", Pkce.create(), victim);
        MockHttpSession attacker = login("probe-active", "probe-pw");
        MvcResult result = mockMvc
            .perform(
                post("/oauth2/authorize").session(attacker).param("client_id", clientId).param("state", state).param("scope", "jdl:read")
            )
            .andReturn();
        String location = result.getResponse().getRedirectedUrl();
        assertThat(location == null || !location.contains("code="))
            .as(String.valueOf(location))
            .isTrue();
    }

    @Test
    void inactiveUserCannotLogIn() throws Exception {
        createUser("probe-inactive", false);
        mockMvc
            .perform(post("/login").with(csrf()).param("username", "probe-inactive").param("password", "probe-pw"))
            .andExpect(status().is3xxRedirection())
            .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/login?error"));
    }

    @Test
    void loginWithoutCsrfIsRefused() throws Exception {
        mockMvc.perform(post("/login").param("username", "user").param("password", "user")).andExpect(status().isForbidden());
    }

    @Test
    void deactivatedUserLosesRefreshAndAccess() throws Exception {
        createUser("probe-active", true);
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read", "probe-active", "probe-pw");
        User user = userRepository.findOneByLogin("probe-active").orElseThrow();
        user.setActivated(false);
        userRepository.saveAndFlush(user);
        MvcResult refresh = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andReturn();
        assertThat(refresh.getResponse().getStatus()).isEqualTo(400);
        int access = mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andReturn()
            .getResponse()
            .getStatus();
        assertThat(access).isEqualTo(401);
    }

    @Autowired
    private io.github.jhipster.online.service.UserService userService;

    @Test
    void deactivationStopsATokenAlreadyInUse() throws Exception {
        createUser("probe-in-use", true);
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read", "probe-in-use", "probe-pw");
        // Used once: its authorization is now cached as active
        mockMvc.perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())).andExpect(status().isOk());

        User user = userRepository.findOneWithAuthoritiesByLogin("probe-in-use").orElseThrow();
        io.github.jhipster.online.service.dto.UserDTO update = new io.github.jhipster.online.service.dto.UserDTO(user);
        update.setActivated(false);
        userService.updateUser(update);

        mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken()))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void anotherResourceOnTokenEndpointIsRefused() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        Pkce pkce = Pkce.create();
        String code = authorizationCode(clientId, "jdl:read", pkce, login("user", "user"));
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("redirect_uri", REDIRECT_URI)
                    .param("client_id", clientId)
                    .param("code_verifier", pkce.verifier())
                    .param("resource", "https://other.example/mcp")
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("invalid_target"));
    }

    @Test
    void codeCannotBeUsedTwice() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        Pkce pkce = Pkce.create();
        String code = authorizationCode(clientId, "jdl:read", pkce, login("user", "user"));
        MockHttpServletRequestBuilder token = post("/oauth2/token")
            .param("grant_type", "authorization_code")
            .param("code", code)
            .param("redirect_uri", REDIRECT_URI)
            .param("client_id", clientId)
            .param("code_verifier", pkce.verifier());
        String first = mockMvc.perform(token).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mockMvc.perform(token).andExpect(status().isBadRequest());
        // RFC 6749 4.1.2 / OAuth 2.1: tokens issued from a replayed code SHOULD be revoked.
        String access = JSON.readTree(first).get("access_token").asString();
        int status = mockMvc
            .perform(get("/mcp/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
            .andReturn()
            .getResponse()
            .getStatus();
        assertThat(status).isEqualTo(401);
    }

    @Test
    void refreshTokenReplayAfterRotation() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read", "user", "user");
        String body = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
        String newRefresh = JSON.readTree(body).get("refresh_token").asString();
        mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "refresh_token")
                    .param("refresh_token", tokens.refreshToken())
                    .param("client_id", clientId)
            )
            .andExpect(status().isBadRequest());
        int status = mockMvc
            .perform(
                post("/oauth2/token").param("grant_type", "refresh_token").param("refresh_token", newRefresh).param("client_id", clientId)
            )
            .andReturn()
            .getResponse()
            .getStatus();
        // The replay revoked the whole grant, the rotated refresh token included
        assertThat(status).isEqualTo(400);
    }

    @Test
    void mcpTrailingSlashAndVariantsNeedAToken() throws Exception {
        for (String path : new String[] { "/mcp", "/mcp/", "/mcp/test/" }) {
            int status = mockMvc.perform(get(path)).andReturn().getResponse().getStatus();
            assertThat(status).as(path).isEqualTo(401);
        }
    }

    @Test
    void revokedClientNeedsConsentAgain() throws Exception {
        String clientId = register("jdl:read", "Probe").get("client_id").asString();
        MockHttpSession session = login("user", "user");
        authorizationCode(clientId, "jdl:read", Pkce.create(), session);
        mcpAuthorizationService.findForUser("user").forEach(c -> mcpAuthorizationService.revoke("user", c.id()));
        MvcResult again = mockMvc
            .perform(authorizeRequest(clientId, "jdl:read", Pkce.create()).session(session))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        assertThat(again.getResponse().getRedirectedUrl()).contains("/oauth2/consent");
    }

    /** An MCP access token must not stand in for the user's login on the authorization endpoint (self-consent). */
    @Test
    void accessTokenCannotDriveTheAuthorizationEndpoint() throws Exception {
        String clientId = register(null, "Probe").get("client_id").asString();
        Tokens tokens = authorize(clientId, "jdl:read", "user", "user");
        Pkce pkce = Pkce.create();
        MvcResult start = mockMvc
            .perform(
                authorizeRequest(clientId, "jdl:read git:write app:generate", pkce).header(
                    HttpHeaders.AUTHORIZATION,
                    "Bearer " + tokens.accessToken()
                )
            )
            .andReturn();
        String location = start.getResponse().getRedirectedUrl();
        if (location != null && location.contains("/oauth2/consent")) {
            UriComponents consent = UriComponentsBuilder.fromUriString(location).build();
            String state = decode(consent.getQueryParams().getFirst("state"));
            MvcResult approved = mockMvc
                .perform(
                    post("/oauth2/authorize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.accessToken())
                        .param("client_id", clientId)
                        .param("state", state)
                        .param("scope", "jdl:read")
                        .param("scope", "git:write")
                        .param("scope", "app:generate")
                )
                .andReturn();
            location = approved.getResponse().getRedirectedUrl();
        }
        assertThat(location == null || !location.contains("code="))
            .as(String.valueOf(location))
            .isTrue();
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
        // As the user service does: a cached copy of a user created by an earlier test has another password hash, and
        // a sign-in checked against it is refused
        cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE).evict(login);
        cacheManager.getCache(UserRepository.USERS_BY_EMAIL_CACHE).evict(user.getEmail());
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
