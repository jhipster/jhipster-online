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

import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the JDBC stores of the authorization server in transactions. The data source does not auto-commit (Hibernate
 * manages its transactions), so a JDBC write made outside a transaction would never be committed.
 */
public final class TransactionalAuthorizationStores {

    private TransactionalAuthorizationStores() {}

    public static RegisteredClientRepository of(RegisteredClientRepository delegate, TransactionTemplate tx) {
        return new RegisteredClientRepository() {
            @Override
            public void save(RegisteredClient registeredClient) {
                tx.executeWithoutResult(status -> delegate.save(registeredClient));
            }

            @Override
            public RegisteredClient findById(String id) {
                return tx.execute(status -> delegate.findById(id));
            }

            @Override
            public RegisteredClient findByClientId(String clientId) {
                return tx.execute(status -> delegate.findByClientId(clientId));
            }
        };
    }

    public static OAuth2AuthorizationService of(OAuth2AuthorizationService delegate, TransactionTemplate tx) {
        return new OAuth2AuthorizationService() {
            @Override
            public void save(OAuth2Authorization authorization) {
                tx.executeWithoutResult(status -> delegate.save(authorization));
            }

            @Override
            public void remove(OAuth2Authorization authorization) {
                tx.executeWithoutResult(status -> delegate.remove(authorization));
            }

            @Override
            public OAuth2Authorization findById(String id) {
                return tx.execute(status -> delegate.findById(id));
            }

            @Override
            public OAuth2Authorization findByToken(String token, OAuth2TokenType tokenType) {
                return tx.execute(status -> delegate.findByToken(token, tokenType));
            }
        };
    }

    public static OAuth2AuthorizationConsentService of(OAuth2AuthorizationConsentService delegate, TransactionTemplate tx) {
        return new OAuth2AuthorizationConsentService() {
            @Override
            public void save(OAuth2AuthorizationConsent authorizationConsent) {
                tx.executeWithoutResult(status -> delegate.save(authorizationConsent));
            }

            @Override
            public void remove(OAuth2AuthorizationConsent authorizationConsent) {
                tx.executeWithoutResult(status -> delegate.remove(authorizationConsent));
            }

            @Override
            public OAuth2AuthorizationConsent findById(String registeredClientId, String principalName) {
                return tx.execute(status -> delegate.findById(registeredClientId, principalName));
            }
        };
    }
}
