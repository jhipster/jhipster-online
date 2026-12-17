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

import io.github.jhipster.online.service.McpAuthorizationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Saves a consent only while the authorization its approval read is still stored. The consent page saves the consent
 * before the authorization: without this check, a consent saved after a revocation would let another authorization
 * request skip the consent page until the save of the authorization is refused and removes it.
 * <p>
 * The save locks the authorization row in the transaction that writes the consent, so it either runs before a revocation
 * (which then deletes both) or sees the row gone and is refused.
 */
public class ConsentGrantGuard implements OAuth2AuthorizationConsentService {

    private final OAuth2AuthorizationConsentService delegate;

    private final RefreshTokenReplayGuard authorizations;

    private final JdbcTemplate jdbcTemplate;

    private final TransactionTemplate transactions;

    /**
     * @param delegate must join the current transaction (see {@link TransactionalAuthorizationStores})
     * @param authorizations tells which authorization the current request read
     */
    public ConsentGrantGuard(
        OAuth2AuthorizationConsentService delegate,
        RefreshTokenReplayGuard authorizations,
        JdbcTemplate jdbcTemplate,
        TransactionTemplate transactions
    ) {
        this.delegate = delegate;
        this.authorizations = authorizations;
        this.jdbcTemplate = jdbcTemplate;
        this.transactions = transactions;
    }

    @Override
    public void save(OAuth2AuthorizationConsent authorizationConsent) {
        String authorizationId = authorizations.loadedAuthorizationId();
        transactions.executeWithoutResult(status -> {
            if (
                authorizationId != null &&
                jdbcTemplate
                    .queryForList(
                        "select id from oauth2_authorization where id = ? and registered_client_id = ? and principal_name = ? for update",
                        String.class,
                        authorizationId,
                        authorizationConsent.getRegisteredClientId(),
                        authorizationConsent.getPrincipalName()
                    )
                    .isEmpty()
            ) {
                throw new OAuth2AuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, "The authorization was revoked while it was being approved", null)
                );
            }
            delegate.save(authorizationConsent);
        });
    }

    @Override
    public void remove(OAuth2AuthorizationConsent authorizationConsent) {
        delegate.remove(authorizationConsent);
    }

    /**
     * The stored consent, only while the client holds a token or a code that still works: the account page lists the
     * client exactly then, so the user can always revoke a consent that can be reused. Once the client holds nothing
     * that works, the consent page is shown again, until the hourly cleanup removes the consent.
     */
    @Override
    public OAuth2AuthorizationConsent findById(String registeredClientId, String principalName) {
        OAuth2AuthorizationConsent consent = delegate.findById(registeredClientId, principalName);
        if (consent == null) {
            return null;
        }
        Object[] parameters = java.util.stream.Stream.concat(
            java.util.stream.Stream.of(registeredClientId, principalName),
            java.util.Arrays.stream(McpAuthorizationService.liveParameters(java.sql.Timestamp.from(java.time.Instant.now())))
        ).toArray();
        Integer live = jdbcTemplate.queryForObject(
            "select count(*) from oauth2_authorization a where a.registered_client_id = ? and a.principal_name = ? and " +
                McpAuthorizationService.LIVE_AUTHORIZATION,
            Integer.class,
            parameters
        );
        return live != null && live > 0 ? consent : null;
    }
}
