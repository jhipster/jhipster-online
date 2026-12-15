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
package io.github.jhipster.online.security.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ends a session of the assistant sign-in page once the account's password changes, or the account is deactivated or
 * deleted: a session opened before must not approve an assistant for the account. A password change revokes the
 * assistants' grants, but the session would otherwise stay signed in until it expires.
 * <p>
 * At sign-in, the session keeps a fingerprint of the stored password hash (a SHA-256 of it, never the password); every
 * request of a signed-in session on the sign-in, consent and authorization pages compares it with the account's
 * current one.
 */
public class SignInSessionCredentialsFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SignInSessionCredentialsFilter.class);

    static final String FINGERPRINT_ATTRIBUTE = SignInSessionCredentialsFilter.class.getName() + ".FINGERPRINT";

    private final JdbcTemplate jdbcTemplate;

    public SignInSessionCredentialsFilter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Signs in as usual, after keeping the fingerprint of the account's credentials in the session. */
    public AuthenticationSuccessHandler successHandler() {
        SavedRequestAwareAuthenticationSuccessHandler signedIn = new SavedRequestAwareAuthenticationSuccessHandler();
        return (request, response, authentication) -> {
            request.getSession().setAttribute(FINGERPRINT_ATTRIBUTE, fingerprint(authentication.getName()));
            signedIn.onAuthenticationSuccess(request, response, authentication);
        };
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        Authentication authentication = session == null ? null : SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof UsernamePasswordAuthenticationToken && authentication.isAuthenticated()) {
            String current = fingerprint(authentication.getName());
            if (current == null || !current.equals(session.getAttribute(FINGERPRINT_ATTRIBUTE))) {
                log.info("A sign-in session of {} ended: the password or the account changed since it signed in", authentication.getName());
                session.invalidate();
                SecurityContextHolder.clearContext();
            }
        }
        filterChain.doFilter(request, response);
    }

    /** The fingerprint of the stored password hash of an active account with this login, or null when there is none. */
    private String fingerprint(String login) {
        List<String> hashes = jdbcTemplate.queryForList(
            "select password_hash from jhi_user where login = ? and activated = true",
            String.class,
            login
        );
        if (hashes.isEmpty() || hashes.get(0) == null) {
            return null;
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(hashes.get(0).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
