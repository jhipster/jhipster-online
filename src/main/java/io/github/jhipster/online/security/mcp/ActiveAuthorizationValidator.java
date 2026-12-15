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

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Refuses MCP access tokens whose authorization was revoked or invalidated (a replayed authorization code
 * invalidates the tokens it gave), and tokens of a deactivated account. Each token carries the ID of its authorization in the
 * {@value #AUTHORIZATION_ID_CLAIM} claim; revoking deletes the authorization row, and tokens stop working within the
 * cache time to live.
 */
public class ActiveAuthorizationValidator implements OAuth2TokenValidator<Jwt> {

    public static final String AUTHORIZATION_ID_CLAIM = "aid";

    private static final OAuth2Error REVOKED = new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "The authorization was revoked", null);

    /** How Spring Authorization Server marks an invalidated token in its JSON metadata. */
    private static final String INVALIDATED_PATTERN = "%\"metadata.token.invalidated\":true%";

    private final JdbcTemplate jdbcTemplate;

    private final Cache<String, Boolean> cache;

    /** Counts evictions, so that a lookup running while one happens does not cache what it read before it. */
    private final AtomicLong evictions = new AtomicLong();

    /** Held by an eviction, and by a lookup while it checks the counter and caches what it read. */
    private final ReentrantLock publication = new ReentrantLock();

    public ActiveAuthorizationValidator(JdbcTemplate jdbcTemplate, Duration cacheTimeToLive) {
        this.jdbcTemplate = jdbcTemplate;
        this.cache = CacheBuilder.newBuilder().maximumSize(10_000).expireAfterWrite(cacheTimeToLive).build();
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        String authorizationId = token.getClaimAsString(AUTHORIZATION_ID_CLAIM);
        if (authorizationId == null) {
            return OAuth2TokenValidatorResult.failure(REVOKED);
        }
        Boolean cached = cache.getIfPresent(authorizationId);
        boolean active;
        if (cached != null) {
            active = cached;
        } else {
            // A revocation between the read and the put must win: the value is cached only when no eviction happened
            // since the read began, checked and put under the lock an eviction takes, so no request ever sees it
            long before = evictions.get();
            active = exists(authorizationId);
            publication.lock();
            try {
                if (evictions.get() == before) {
                    cache.put(authorizationId, active);
                }
            } finally {
                publication.unlock();
            }
        }
        return active ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(REVOKED);
    }

    /** Forgets what the cache knows about this authorization, after a revocation on this instance. */
    public void evict(String authorizationId) {
        publication.lock();
        try {
            evictions.incrementAndGet();
            cache.invalidate(authorizationId);
        } finally {
            publication.unlock();
        }
    }

    private boolean exists(String authorizationId) {
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from oauth2_authorization a join jhi_user u on u.login = a.principal_name " +
                "where a.id = ? and a.access_token_value is not null and u.activated = true " +
                "and (a.access_token_metadata is null or a.access_token_metadata not like ?)",
            Integer.class,
            authorizationId,
            INVALIDATED_PATTERN
        );
        return count != null && count > 0;
    }
}
