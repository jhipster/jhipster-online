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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;

class ActiveAuthorizationValidatorTest {

    private static final Jwt TOKEN = Jwt.withTokenValue("token")
        .header("alg", "RS256")
        .claim(ActiveAuthorizationValidator.AUTHORIZATION_ID_CLAIM, "authorization-1")
        .build();

    @Test
    void aRevocationOnOneInstanceIsSeenAtOnceByAnother() {
        // One database, two instances: the authorization row exists until the first instance revokes it
        AtomicInteger rows = new AtomicInteger(1);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(), any())).thenAnswer(invocation -> rows.get());
        ActiveAuthorizationValidator first = new ActiveAuthorizationValidator(jdbcTemplate, Duration.ofMinutes(1));
        ActiveAuthorizationValidator second = new ActiveAuthorizationValidator(jdbcTemplate, Duration.ofMinutes(1));
        assertThat(first.validate(TOKEN).hasErrors()).isFalse();
        assertThat(second.validate(TOKEN).hasErrors()).isFalse();

        rows.set(0);

        assertThat(first.validate(TOKEN).hasErrors()).isTrue();
        assertThat(second.validate(TOKEN).hasErrors()).isTrue();
    }

    @Test
    void aRevokedAuthorizationIsReadOnceThenRefusedFromTheCache() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(0);
        ActiveAuthorizationValidator validator = new ActiveAuthorizationValidator(jdbcTemplate, Duration.ofMinutes(1));

        assertThat(validator.validate(TOKEN).hasErrors()).isTrue();
        assertThat(validator.validate(TOKEN).hasErrors()).isTrue();

        verify(jdbcTemplate, times(1)).queryForObject(anyString(), eq(Integer.class), any(), any());
    }
}
