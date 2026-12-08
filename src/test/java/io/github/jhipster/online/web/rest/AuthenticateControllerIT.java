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
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.AuthorityRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.security.AuthoritiesConstants;
import io.github.jhipster.online.web.rest.vm.LoginVM;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for the {@link AuthenticateController} REST controller.
 */
@AutoConfigureMockMvc
@IntegrationTest
class AuthenticateControllerIT {

    @Autowired
    private ObjectMapper om;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthorityRepository authorityRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @Transactional
    void testAuthorize() throws Exception {
        User user = new User();
        user.setLogin("user-jwt-controller");
        user.setEmail("user-jwt-controller@example.com");
        user.setActivated(true);
        user.setPassword(passwordEncoder.encode("test"));

        userRepository.saveAndFlush(user);

        LoginVM login = new LoginVM();
        login.setUsername("user-jwt-controller");
        login.setPassword("test");
        mockMvc
            .perform(post("/api/authenticate").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(login)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id_token").isString())
            .andExpect(jsonPath("$.id_token").isNotEmpty())
            .andExpect(header().string("Authorization", not(nullValue())))
            .andExpect(header().string("Authorization", not(is(emptyString()))));
    }

    @Test
    @Transactional
    void testAuthorizeWithRememberMe() throws Exception {
        User user = new User();
        user.setLogin("user-jwt-controller-remember-me");
        user.setEmail("user-jwt-controller-remember-me@example.com");
        user.setActivated(true);
        user.setPassword(passwordEncoder.encode("test"));

        userRepository.saveAndFlush(user);

        LoginVM login = new LoginVM();
        login.setUsername("user-jwt-controller-remember-me");
        login.setPassword("test");
        login.setRememberMe(true);
        mockMvc
            .perform(post("/api/authenticate").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(login)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id_token").isString())
            .andExpect(jsonPath("$.id_token").isNotEmpty())
            .andExpect(header().string("Authorization", not(nullValue())))
            .andExpect(header().string("Authorization", not(is(emptyString()))));
    }

    @Test
    void testAuthorizeFails() throws Exception {
        LoginVM login = new LoginVM();
        login.setUsername("wrong-user");
        login.setPassword("wrong password");
        mockMvc
            .perform(post("/api/authenticate").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(login)))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.id_token").doesNotExist())
            .andExpect(header().doesNotExist("Authorization"));
    }

    @Test
    @Transactional
    void testIssuedTokenAuthenticatesApiCallsWithItsAuthorities() throws Exception {
        User user = new User();
        user.setLogin("user-jwt-roundtrip");
        user.setEmail("user-jwt-roundtrip@example.com");
        user.setActivated(true);
        user.setPassword(passwordEncoder.encode("test"));
        user.setAuthorities(
            new HashSet<>(
                Set.of(
                    authorityRepository.findById(AuthoritiesConstants.USER).orElseThrow(),
                    authorityRepository.findById(AuthoritiesConstants.ADMIN).orElseThrow()
                )
            )
        );
        userRepository.saveAndFlush(user);

        LoginVM login = new LoginVM();
        login.setUsername("user-jwt-roundtrip");
        login.setPassword("test");
        String body = mockMvc
            .perform(post("/api/authenticate").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(login)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
        String token = om.readTree(body).get("id_token").asString();

        // The "auth" claim keeps the comma-separated format of the tokens issued before the upgrade
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        assertThat(om.readTree(payload).get("auth").asString()).contains(",");

        mockMvc
            .perform(get("/api/account").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.login").value("user-jwt-roundtrip"));
        // ROLE_ADMIN must be read from the token for admin-only endpoints
        mockMvc.perform(get("/api/users").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }

    @Test
    void testInvalidTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/account").header("Authorization", "Bearer not-a-token")).andExpect(status().isUnauthorized());
    }

    @Test
    @Transactional
    void testInvalidOrExpiredTokenIsIgnoredOnPublicEndpoints() throws Exception {
        User user = new User();
        user.setLogin("user-jwt-stale-token");
        user.setEmail("user-jwt-stale-token@example.com");
        user.setActivated(true);
        user.setPassword(passwordEncoder.encode("test"));
        userRepository.saveAndFlush(user);

        LoginVM login = new LoginVM();
        login.setUsername("user-jwt-stale-token");
        login.setPassword("test");
        // A client that still sends a stale token must be able to sign in again
        String staleToken = "eyJhbGciOiJIUzUxMiJ9.eyJzdWIiOiJhZG1pbiIsImF1dGgiOiJST0xFX0FETUlOIiwiZXhwIjoxfQ.c2lnbmF0dXJl";
        mockMvc
            .perform(
                post("/api/authenticate")
                    .header("Authorization", "Bearer " + staleToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(login))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id_token").isNotEmpty());
        mockMvc.perform(get("/api/account").header("Authorization", "Bearer " + staleToken)).andExpect(status().isUnauthorized());
    }

    @Test
    void testUnauthorizedAnswersWithProblemDetails() throws Exception {
        // The Angular alert reads "message" from the body: a 401 must not have an empty body
        mockMvc
            .perform(get("/api/account"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().exists("WWW-Authenticate"))
            .andExpect(jsonPath("$.status").value(401))
            .andExpect(jsonPath("$.message").value("error.http.401"));
    }

    @Test
    @WithMockUser(authorities = AuthoritiesConstants.USER)
    void testForbiddenAnswersWithProblemDetails() throws Exception {
        mockMvc
            .perform(get("/management/env"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403))
            .andExpect(jsonPath("$.message").value("error.http.403"));
    }
}
