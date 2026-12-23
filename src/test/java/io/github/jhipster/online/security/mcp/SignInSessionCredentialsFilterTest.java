/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 * <p>
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.jhipster.online.security.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;

/** The sign-in session keeps the fingerprint of the password hash the submitted password was checked against. */
class SignInSessionCredentialsFilterTest {

    private static final String LOGIN = "jane";

    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    private final String oldHash = encoder.encode("old-password");
    private final String newHash = encoder.encode("new-password");
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final SignInSessionCredentialsFilter filter = new SignInSessionCredentialsFilter(jdbcTemplate);

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Authentication signIn(String password) {
        DaoAuthenticationProvider provider = SignInSessionCredentialsFilter.authenticationProvider(login ->
            User.withUsername(LOGIN).password(oldHash).roles("USER").build()
        );
        provider.setPasswordEncoder(encoder);
        provider.setForcePrincipalAsString(true);
        return provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(LOGIN, password));
    }

    private void storedHashIs(String hash) {
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), eq(LOGIN))).thenReturn(List.of(hash));
    }

    @Test
    void aSignInKeepsTheFingerprintOfTheCheckedHash() throws Exception {
        Authentication authentication = signIn("old-password");
        storedHashIs(oldHash);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.successHandler().onAuthenticationSuccess(request, response, authentication);

        assertThat(request.getSession(false).getAttribute(SignInSessionCredentialsFilter.FINGERPRINT_ATTRIBUTE)).isEqualTo(
            SignInSessionCredentialsFilter.fingerprintOf(oldHash)
        );
        assertThat(response.getRedirectedUrl()).doesNotContain("error");
    }

    @Test
    void aPasswordChangedAfterTheCheckRefusesTheSignIn() throws Exception {
        // The submitted password matched the old hash, then a reset stored a new one before the sign-in ended
        Authentication authentication = signIn("old-password");
        SecurityContextHolder.getContext().setAuthentication(authentication);
        storedHashIs(newHash);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.successHandler().onAuthenticationSuccess(request, response, authentication);

        assertThat(request.getSession(false)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/login?changed");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void aRefusedSignInKeepsTheAssistantsAuthorizationRequest() throws Exception {
        Authentication authentication = signIn("old-password");
        storedHashIs(newHash);
        MockHttpServletRequest authorize = new MockHttpServletRequest("GET", "/oauth2/authorize");
        authorize.setQueryString("response_type=code&client_id=assistant");
        MockHttpServletResponse ignored = new MockHttpServletResponse();
        new HttpSessionRequestCache().saveRequest(authorize, ignored);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/login");
        HttpSession oldSession = authorize.getSession(false);
        request.setSession(oldSession);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.successHandler().onAuthenticationSuccess(request, response, authentication);

        HttpSession newSession = request.getSession(false);
        assertThat(newSession).isNotNull().isNotSameAs(oldSession);
        assertThat(newSession.getAttribute(SignInSessionCredentialsFilter.FINGERPRINT_ATTRIBUTE)).isNull();
        SavedRequest kept = new HttpSessionRequestCache().getRequest(request, response);
        assertThat(kept).isNotNull();
        assertThat(kept.getRedirectUrl()).contains("/oauth2/authorize").contains("client_id=assistant");
        assertThat(response.getRedirectedUrl()).isEqualTo("/login?changed");
    }
}
