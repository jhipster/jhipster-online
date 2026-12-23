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
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ends a session of the assistant sign-in page once the account's password changes, or the account is deactivated or
 * deleted: a session opened before must not approve an assistant for the account. A password change revokes the
 * assistants' grants, but the session would otherwise stay signed in until it expires.
 * <p>
 * At sign-in, the session keeps a fingerprint of the password hash the submitted password was checked against (a
 * SHA-256 of it, never the password); every request of a signed-in session on the sign-in, consent and authorization
 * pages compares it with the account's current one. A sign-in whose hash was replaced between the check and the end of
 * the sign-in is refused: the session would otherwise keep the new password's fingerprint for the old password.
 */
public class SignInSessionCredentialsFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SignInSessionCredentialsFilter.class);

    static final String FINGERPRINT_ATTRIBUTE = SignInSessionCredentialsFilter.class.getName() + ".FINGERPRINT";

    /** The session attribute where {@link HttpSessionRequestCache} keeps the request that sent the user to sign in. */
    static final String SAVED_REQUEST_ATTRIBUTE = "SPRING_SECURITY_SAVED_REQUEST";

    /** The query parameter of the sign-in page that says a sign-in was refused because the credentials changed. */
    static final String CREDENTIALS_CHANGED_PARAMETER = "changed";

    private final JdbcTemplate jdbcTemplate;

    public SignInSessionCredentialsFilter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * The fingerprint of the password hash the current sign-in was checked against, from the provider to the success
     * handler: both run on the request's thread, one after the other.
     */
    private static final ThreadLocal<String> VERIFIED_FINGERPRINT = new ThreadLocal<>();

    /**
     * A {@link DaoAuthenticationProvider} that records, for the success handler, the fingerprint of the password hash
     * it checked the submitted password against.
     */
    public static DaoAuthenticationProvider authenticationProvider(UserDetailsService userDetailsService) {
        return new DaoAuthenticationProvider(userDetailsService) {
            @Override
            public Authentication authenticate(Authentication authentication) {
                VERIFIED_FINGERPRINT.remove();
                return super.authenticate(authentication);
            }

            @Override
            protected Authentication createSuccessAuthentication(Object principal, Authentication authentication, UserDetails user) {
                VERIFIED_FINGERPRINT.set(fingerprintOf(user.getPassword()));
                return super.createSuccessAuthentication(principal, authentication, user);
            }
        };
    }

    /**
     * Signs in as usual, after keeping the fingerprint of the verified credentials in the session; refuses the sign-in
     * when the account's credentials changed since they were checked. A refused sign-in keeps the assistant's
     * authorization request in the new session, so signing in again goes back to the assistant.
     */
    public AuthenticationSuccessHandler successHandler() {
        SavedRequestAwareAuthenticationSuccessHandler signedIn = new SavedRequestAwareAuthenticationSuccessHandler();
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        return (request, response, authentication) -> {
            String verified = VERIFIED_FINGERPRINT.get();
            VERIFIED_FINGERPRINT.remove();
            String current = fingerprint(authentication.getName());
            if (verified == null || current == null || !current.equals(verified)) {
                log.info("A sign-in of {} was refused: the password or the account changed while it was checked", authentication.getName());
                SavedRequest authorizationRequest = requestCache.getRequest(request, response);
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                if (authorizationRequest != null) {
                    request.getSession(true).setAttribute(SAVED_REQUEST_ATTRIBUTE, authorizationRequest);
                }
                response.sendRedirect(request.getRequestURI() + "?" + CREDENTIALS_CHANGED_PARAMETER);
                return;
            }
            request.getSession().setAttribute(FINGERPRINT_ATTRIBUTE, current);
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
        return hashes.isEmpty() ? null : fingerprintOf(hashes.get(0));
    }

    /** The SHA-256 of a stored password hash, or null for none. */
    static String fingerprintOf(String passwordHash) {
        if (passwordHash == null) {
            return null;
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(passwordHash.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
