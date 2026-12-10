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

package io.github.jhipster.online.web;

import io.github.jhipster.online.config.McpSecurityConfiguration;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.security.mcp.McpRegisteredClientRepository;
import io.github.jhipster.online.security.mcp.McpScopes;
import java.net.URI;
import java.security.Principal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The login and consent pages of the MCP authorization server.
 */
@Controller
public class McpLoginController {

    private static final OAuth2TokenType STATE_TOKEN_TYPE = new OAuth2TokenType(OAuth2ParameterNames.STATE);

    private final RegisteredClientRepository registeredClientRepository;

    private final OAuth2AuthorizationConsentService authorizationConsentService;

    private final OAuth2AuthorizationService authorizationService;

    private final UserRepository userRepository;

    public McpLoginController(
        RegisteredClientRepository registeredClientRepository,
        OAuth2AuthorizationConsentService authorizationConsentService,
        OAuth2AuthorizationService authorizationService,
        UserRepository userRepository
    ) {
        this.registeredClientRepository = registeredClientRepository;
        this.authorizationConsentService = authorizationConsentService;
        this.authorizationService = authorizationService;
        this.userRepository = userRepository;
    }

    @GetMapping(McpSecurityConfiguration.LOGIN_PAGE)
    public String login() {
        return "mcp/login";
    }

    @GetMapping(McpSecurityConfiguration.CONSENT_PAGE)
    public String consent(
        Principal principal,
        Model model,
        @RequestParam(OAuth2ParameterNames.CLIENT_ID) String clientId,
        @RequestParam(OAuth2ParameterNames.SCOPE) String scope,
        @RequestParam(OAuth2ParameterNames.STATE) String state
    ) {
        RegisteredClient client = registeredClientRepository.findByClientId(clientId);
        if (client == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown client");
        }
        OAuth2AuthorizationConsent previousConsent = authorizationConsentService.findById(client.getId(), principal.getName());
        Set<String> alreadyApproved = previousConsent != null ? previousConsent.getScopes() : Set.of();

        List<ScopeView> scopesToApprove = new ArrayList<>();
        List<ScopeView> previouslyApproved = new ArrayList<>();
        for (String requested : new LinkedHashSet<>(List.of(scope.split(" ")))) {
            if (!McpScopes.isKnown(requested)) {
                continue;
            }
            ScopeView view = new ScopeView(requested, McpScopes.describe(requested));
            if (alreadyApproved.contains(requested)) {
                previouslyApproved.add(view);
            } else {
                scopesToApprove.add(view);
            }
        }

        Optional<User> user = userRepository.findOneByLogin(principal.getName());
        model.addAttribute("clientId", clientId);
        model.addAttribute("clientName", client.getClientName());
        model.addAttribute("metadataDocumentHost", isMetadataDocument(clientId) ? URI.create(clientId).getHost() : null);
        model.addAttribute("redirectHost", redirectHost(state));
        model.addAttribute("state", state);
        model.addAttribute("scopes", scopesToApprove);
        model.addAttribute("previouslyApprovedScopes", previouslyApproved);
        model.addAttribute("login", principal.getName());
        model.addAttribute("githubUser", user.map(User::getGithubUser).orElse(null));
        model.addAttribute("gitlabUser", user.map(User::getGitlabUser).orElse(null));
        return "mcp/consent";
    }

    /** The same test the repository uses to fetch the document, so the page names who published it. */
    private boolean isMetadataDocument(String clientId) {
        return (
            registeredClientRepository instanceof McpRegisteredClientRepository repository && repository.isMetadataDocumentClient(clientId)
        );
    }

    /** Where the client will get the answer, so the user can spot a client that pretends to be another one. */
    private String redirectHost(String state) {
        OAuth2Authorization authorization = authorizationService.findByToken(state, STATE_TOKEN_TYPE);
        if (authorization == null) {
            return null;
        }
        OAuth2AuthorizationRequest request = authorization.getAttribute(OAuth2AuthorizationRequest.class.getName());
        if (request == null || request.getRedirectUri() == null) {
            return null;
        }
        URI uri = URI.create(request.getRedirectUri());
        // Only the scheme, host and port: never the user information, which a browser does not go to
        if (uri.getHost() == null) {
            return uri.getScheme() + ":";
        }
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() != -1 ? ":" + uri.getPort() : "");
    }

    public record ScopeView(String name, String description) {}
}
