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

import static io.github.jhipster.online.security.SecurityUtils.JWT_ALGORITHM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.jhipster.online.management.SecurityMetersService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class SecurityJwtConfigurationTest {

    private static final String BASE64_SECRET = Base64.getEncoder().encodeToString("b".repeat(64).getBytes());

    private static final String SECRET = "s".repeat(64);

    private final SecurityMetersService metersService = new SecurityMetersService(new SimpleMeterRegistry());

    @AfterEach
    void resetRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void usesTheBase64SecretWhenNoPlainSecretIsSet() {
        SecurityJwtConfiguration config = configuration("");

        String token = sign(config.jwtEncoder());

        assertThat(config.jwtDecoder(metersService).decode(token).getSubject()).isEqualTo("user");
        assertThat(token).isEqualTo(sign(configuration("").jwtEncoder()));
    }

    @Test
    void prefersThePlainSecretAsTheOldTokenProviderDid() {
        SecurityJwtConfiguration config = configuration(SECRET);

        assertThat(config.jwtDecoder(metersService).decode(sign(config.jwtEncoder())).getSubject()).isEqualTo("user");
        // A token signed with the base64 placeholder must be refused when the plain secret is set
        String placeholderToken = sign(configuration("").jwtEncoder());
        JwtDecoder decoder = config.jwtDecoder(metersService);
        assertThatThrownBy(() -> decoder.decode(placeholderToken)).isInstanceOf(JwtException.class);
    }

    @Test
    void decodesAValidTokenOncePerRequest() {
        SecurityJwtConfiguration config = configuration("");
        JwtDecoder decoder = config.jwtDecoder(metersService);
        String token = sign(config.jwtEncoder());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));

        Jwt first = decoder.decode(token);

        assertThat(decoder.decode(token)).isSameAs(first);
        // Another token in the same request is decoded on its own
        String other = sign(config.jwtEncoder(), "other");
        assertThat(decoder.decode(other).getSubject()).isEqualTo("other");
    }

    @Test
    void decodesAgainOutsideARequest() {
        SecurityJwtConfiguration config = configuration("");
        JwtDecoder decoder = config.jwtDecoder(metersService);
        String token = sign(config.jwtEncoder());

        assertThat(decoder.decode(token)).isNotSameAs(decoder.decode(token));
    }

    private static SecurityJwtConfiguration configuration(String secret) {
        SecurityJwtConfiguration config = new SecurityJwtConfiguration();
        ReflectionTestUtils.setField(config, "jwtKey", BASE64_SECRET);
        ReflectionTestUtils.setField(config, "jwtSecret", secret);
        return config;
    }

    private static String sign(JwtEncoder encoder) {
        return sign(encoder, "user");
    }

    private static String sign(JwtEncoder encoder, String subject) {
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(subject).expiresAt(Instant.parse("2100-01-01T00:00:00Z")).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(JWT_ALGORITHM).build(), claims)).getTokenValue();
    }
}
