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

package io.github.jhipster.online.mcp;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Gets real MCP access tokens through the authorization code flow, as a client would. */
final class McpTestTokens {

    static final String RESOURCE = "http://localhost/mcp";

    private static final String REDIRECT_URI = "http://127.0.0.1:9999/callback";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MockMvc mockMvc;

    McpTestTokens(MockMvc mockMvc) {
        this.mockMvc = mockMvc;
    }

    /** An access token for the user {@code login} (password equal to the login) with these scopes. */
    String accessToken(String login, String scope) throws Exception {
        String clientId = register(scope);
        MockHttpSession session = new MockHttpSession();
        mockMvc
            .perform(post("/login").session(session).with(csrf()).param("username", login).param("password", login))
            .andExpect(status().is3xxRedirection());
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String challenge = Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        MvcResult authorize = mockMvc
            .perform(
                get("/oauth2/authorize")
                    .session(session)
                    .queryParam("response_type", "code")
                    .queryParam("client_id", clientId)
                    .queryParam("redirect_uri", REDIRECT_URI)
                    .queryParam("scope", scope)
                    .queryParam("state", "s")
                    .queryParam("code_challenge", challenge)
                    .queryParam("code_challenge_method", "S256")
                    .queryParam("resource", RESOURCE)
            )
            .andExpect(status().is3xxRedirection())
            .andReturn();
        UriComponents consent = UriComponentsBuilder.fromUriString(authorize.getResponse().getRedirectedUrl()).build();
        String state = decode(consent.getQueryParams().getFirst("state"));
        var approve = post("/oauth2/authorize").session(session).param("client_id", clientId).param("state", state);
        for (String s : scope.split(" ")) {
            approve.param("scope", s);
        }
        MvcResult approved = mockMvc.perform(approve).andExpect(status().is3xxRedirection()).andReturn();
        String code = decode(
            UriComponentsBuilder.fromUriString(approved.getResponse().getRedirectedUrl()).build().getQueryParams().getFirst("code")
        );
        MvcResult token = mockMvc
            .perform(
                post("/oauth2/token")
                    .param("grant_type", "authorization_code")
                    .param("code", code)
                    .param("redirect_uri", REDIRECT_URI)
                    .param("client_id", clientId)
                    .param("code_verifier", verifier)
                    .param("resource", RESOURCE)
            )
            .andExpect(status().isOk())
            .andReturn();
        return JSON.readTree(token.getResponse().getContentAsString()).get("access_token").asString();
    }

    private String register(String scope) throws Exception {
        String body =
            "{\"client_name\":\"Test client\",\"redirect_uris\":[\"" +
            REDIRECT_URI +
            "\"],\"token_endpoint_auth_method\":\"none\",\"grant_types\":[\"authorization_code\",\"refresh_token\"]," +
            "\"response_types\":[\"code\"],\"scope\":\"" +
            scope +
            "\"}";
        MvcResult result = mockMvc
            .perform(post("/oauth2/register").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andReturn();
        JsonNode registered = JSON.readTree(result.getResponse().getContentAsString());
        return registered.get("client_id").asString();
    }

    private static String decode(String value) {
        return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
