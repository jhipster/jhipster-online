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

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.security.mcp.ActiveAuthorizationValidator;
import io.github.jhipster.online.security.mcp.ClientMetadataDocumentFetcher;
import io.github.jhipster.online.security.mcp.ConsentGrantGuard;
import io.github.jhipster.online.security.mcp.IssuerAuthorizationResponseHandlers;
import io.github.jhipster.online.security.mcp.McpAccessDeniedHandler;
import io.github.jhipster.online.security.mcp.McpClientPolicy;
import io.github.jhipster.online.security.mcp.McpRefreshTokenGenerator;
import io.github.jhipster.online.security.mcp.McpRegisteredClientRepository;
import io.github.jhipster.online.security.mcp.McpScopes;
import io.github.jhipster.online.security.mcp.McpSigningKeys;
import io.github.jhipster.online.security.mcp.PublicClientRefreshTokenAuthentication;
import io.github.jhipster.online.security.mcp.RefreshTokenReplayGuard;
import io.github.jhipster.online.security.mcp.ResourceIndicatorFilter;
import io.github.jhipster.online.security.mcp.SignInSessionCredentialsFilter;
import io.github.jhipster.online.security.mcp.TransactionalAuthorizationStores;
import io.github.jhipster.online.service.RateLimitService;
import io.github.jhipster.online.web.filter.RateLimitFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2ClientRegistration;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationContext;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationValidator;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationContext;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationValidator;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.converter.OAuth2ClientRegistrationRegisteredClientConverter;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.token.DelegatingOAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tech.jhipster.config.JHipsterConstants;

/**
 * Security of the MCP endpoint: an OAuth 2.1 authorization server (Spring Authorization Server), the login and
 * consent pages it sends users to, and the resource server that protects {@code /mcp}.
 * <p>
 * These chains come before the website chain of {@link SecurityConfiguration}. MCP access tokens are RS256 JWTs for
 * the MCP resource only; the website's HS512 tokens are not accepted on {@code /mcp}, and MCP tokens are not accepted
 * by the website.
 */
@Configuration
public class McpSecurityConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(McpSecurityConfiguration.class);

    public static final String LOGIN_PAGE = "/login";

    public static final String CONSENT_PAGE = "/oauth2/consent";

    /**
     * Ends the session of the login and consent pages: the website calls it when the user signs out, so the next person
     * on the same browser does not reach the consent page as that user. It keeps the user's assistant grants.
     */
    public static final String SIGN_OUT = "/login/sign-out";

    public static final String CONSENT_ACTION = "consent_action";

    private static final String PROTECTED_RESOURCE_METADATA_PATH = "/.well-known/oauth-protected-resource";

    /**
     * Authorization server endpoints limited per client address. Revocation and introspection are here too: they look
     * up the client, and a client ID metadata document is fetched (and its client stored) on the first lookup.
     */
    private static final Set<String> RATE_LIMITED_PATHS = Set.of(
        "/oauth2/authorize",
        "/oauth2/token",
        "/oauth2/register",
        "/oauth2/revoke",
        "/oauth2/introspect"
    );

    /** Pages of the sign-in chain limited per client address. The consent page looks up the client like the endpoints above. */
    private static final Set<String> RATE_LIMITED_PAGES = Set.of(LOGIN_PAGE, CONSENT_PAGE);

    private static final String PAGE_CONTENT_SECURITY_POLICY =
        "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'";

    private final ApplicationProperties.Mcp properties;

    public McpSecurityConfiguration(ApplicationProperties applicationProperties) {
        this.properties = applicationProperties.getMcp();
    }

    @Bean
    public RSAKey mcpSigningKey(Environment environment) {
        return signingKey(properties, environment);
    }

    /**
     * The key that signs MCP access tokens. In production it must be configured: a key made at startup would sign
     * out every MCP client at each restart and differ from one instance to the next, so the application refuses to
     * start without one.
     */
    static RSAKey signingKey(ApplicationProperties.Mcp properties, Environment environment) {
        if (StringUtils.isBlank(properties.getSigningKey())) {
            if (environment.acceptsProfiles(Profiles.of(JHipsterConstants.SPRING_PROFILE_PRODUCTION))) {
                throw new IllegalStateException(
                    "application.mcp.signing-key (environment variable MCP_SIGNING_KEY) must be set in production: " +
                        "a PKCS#8 PEM RSA private key, the same on every instance. " +
                        "Generate one with: openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072"
                );
            }
            LOG.warn(
                "application.mcp.signing-key is not set: generating a key, so MCP access tokens stop working on restart " +
                    "and are not shared between instances. It is required in production."
            );
            return McpSigningKeys.generate();
        }
        return McpSigningKeys.fromPem(properties.getSigningKey());
    }

    @Bean
    public JWKSource<SecurityContext> mcpJwkSource(RSAKey mcpSigningKey) {
        return new ImmutableJWKSet<>(new JWKSet(mcpSigningKey));
    }

    @Bean
    public AuthorizationServerSettings authorizationServerSettings(Environment environment) {
        return AuthorizationServerSettings.builder().issuer(issuer(properties, environment)).build();
    }

    /** The placeholder of {@code jhipster.mail.base-url} in application-prod.yml, which the issuer falls back to. */
    static final String BASE_URL_PLACEHOLDER = "my-server-url-to-change";

    /**
     * The public URL of this server: the OAuth issuer, and {@code <issuer>/mcp} is the MCP resource. Tokens carry it and
     * clients check it, so in production it must be this server's real URL: the application refuses to start when it
     * is empty (the development default is then left), still the placeholder of {@code jhipster.mail.base-url}, or not
     * an absolute http(s) URL.
     */
    static String issuer(ApplicationProperties.Mcp properties, Environment environment) {
        String issuer = properties.getIssuer();
        if (environment.acceptsProfiles(Profiles.of(JHipsterConstants.SPRING_PROFILE_PRODUCTION))) {
            if (!properties.isIssuerConfigured()) {
                // MCP_ISSUER set to an empty string leaves the development default, which must never be advertised
                throw new IllegalStateException(
                    "application.mcp.issuer (environment variable MCP_ISSUER) is empty: set it in production to the public URL " +
                        "of this server, such as https://start.jhipster.tech, or leave MCP_ISSUER unset to fall back to " +
                        "jhipster.mail.base-url."
                );
            }
            URI uri = issuer == null ? null : URI.create(issuer);
            boolean absolute = uri != null && uri.getHost() != null && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()));
            if (!absolute || issuer.contains(BASE_URL_PLACEHOLDER)) {
                throw new IllegalStateException(
                    "application.mcp.issuer (environment variable MCP_ISSUER) must be set in production to the public URL " +
                        "of this server, such as https://start.jhipster.tech: it is \"" +
                        issuer +
                        "\". When MCP_ISSUER is not set, it falls back to jhipster.mail.base-url."
                );
            }
        }
        return issuer;
    }

    @Bean
    public McpClientPolicy mcpClientPolicy() {
        return new McpClientPolicy(properties);
    }

    @Bean
    public RegisteredClientRepository registeredClientRepository(
        JdbcTemplate jdbcTemplate,
        McpClientPolicy policy,
        PlatformTransactionManager transactionManager
    ) {
        ApplicationProperties.Mcp.ClientMetadata clientMetadata = properties.getClientMetadata();
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        return new McpRegisteredClientRepository(
            TransactionalAuthorizationStores.of(new JdbcRegisteredClientRepository(jdbcTemplate), transactions),
            jdbcTemplate,
            policy,
            clientMetadata.isEnabled() ? new ClientMetadataDocumentFetcher(clientMetadata) : null,
            clientMetadata.getCacheTimeToLive(),
            transactions
        );
    }

    @Bean
    public RefreshTokenReplayGuard authorizationService(
        JdbcTemplate jdbcTemplate,
        RegisteredClientRepository registeredClientRepository,
        PlatformTransactionManager transactionManager
    ) {
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        return new RefreshTokenReplayGuard(
            TransactionalAuthorizationStores.of(new JdbcOAuth2AuthorizationService(jdbcTemplate, registeredClientRepository), transactions),
            jdbcTemplate,
            transactions
        );
    }

    @Bean
    public OAuth2AuthorizationConsentService authorizationConsentService(
        JdbcTemplate jdbcTemplate,
        RegisteredClientRepository registeredClientRepository,
        PlatformTransactionManager transactionManager,
        RefreshTokenReplayGuard authorizationService
    ) {
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        return new ConsentGrantGuard(
            TransactionalAuthorizationStores.of(
                new JdbcOAuth2AuthorizationConsentService(jdbcTemplate, registeredClientRepository),
                transactions
            ),
            authorizationService,
            jdbcTemplate,
            transactions
        );
    }

    @Bean
    public ActiveAuthorizationValidator activeAuthorizationValidator(JdbcTemplate jdbcTemplate) {
        return new ActiveAuthorizationValidator(jdbcTemplate, Duration.ofSeconds(30));
    }

    /**
     * Access tokens: audience is the MCP resource, {@code aid} is the authorization they belong to. A token is only
     * issued or refreshed for an activated account.
     */
    @Bean
    public OAuth2TokenCustomizer<JwtEncodingContext> mcpAccessTokenCustomizer(UserRepository userRepository) {
        return context -> {
            if (!OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
                return;
            }
            String login = context.getPrincipal().getName();
            Optional<User> user = userRepository.findOneByLogin(login);
            if (user.isEmpty() || !user.get().getActivated()) {
                throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT, "The account is not active", null));
            }
            // A mutable list: the claims are stored as JSON with the authorization, and Jackson only reads back allowed types.
            context.getClaims().audience(new ArrayList<>(List.of(properties.getResource())));
            OAuth2Authorization authorization = context.getAuthorization();
            if (authorization != null) {
                context.getClaims().claim(ActiveAuthorizationValidator.AUTHORIZATION_ID_CLAIM, authorization.getId());
            }
        };
    }

    /**
     * The order matters: the authorization server chain first, then the login pages, then {@code /mcp}. The website
     * chain catches everything else.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain mcpAuthorizationServerFilterChain(
        HttpSecurity http,
        RegisteredClientRepository registeredClientRepository,
        OAuth2AuthorizationService authorizationService,
        OAuth2AuthorizationConsentService authorizationConsentService,
        JWKSource<SecurityContext> mcpJwkSource,
        OAuth2TokenCustomizer<JwtEncodingContext> mcpAccessTokenCustomizer,
        McpClientPolicy policy,
        RateLimitService rateLimitService,
        RSAKey mcpSigningKey,
        ActiveAuthorizationValidator activeAuthorizationValidator,
        JdbcTemplate jdbcTemplate
    ) {
        OAuth2AuthorizationServerConfigurer authorizationServer = new OAuth2AuthorizationServerConfigurer();
        JwtGenerator jwtGenerator = new JwtGenerator(new NimbusJwtEncoder(mcpJwkSource));
        jwtGenerator.setJwtCustomizer(mcpAccessTokenCustomizer);
        OAuth2TokenGenerator<?> tokenGenerator = new DelegatingOAuth2TokenGenerator(jwtGenerator, new McpRefreshTokenGenerator());
        String issuer = properties.getIssuer();

        RequestMatcher preflight = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.OPTIONS, "/oauth2/**");
        RequestMatcher wellKnownPreflight = PathPatternRequestMatcher.withDefaults().matcher(
            HttpMethod.OPTIONS,
            "/.well-known/oauth-authorization-server/**"
        );
        http.securityMatcher(new OrRequestMatcher(authorizationServer.getEndpointsMatcher(), preflight, wellKnownPreflight))
            .with(authorizationServer, as ->
                as
                    .registeredClientRepository(registeredClientRepository)
                    .authorizationService(authorizationService)
                    .authorizationConsentService(authorizationConsentService)
                    .tokenGenerator(tokenGenerator)
                    .authorizationEndpoint(endpoint ->
                        endpoint
                            .consentPage(CONSENT_PAGE)
                            .authorizationCodeRequestAuthenticationValidator(
                                new OAuth2AuthorizationCodeRequestAuthenticationValidator().andThen(McpSecurityConfiguration::requireScope)
                            )
                            .authenticationProviders(providers -> providers.forEach(McpSecurityConfiguration::configureConsent))
                            .authorizationResponseHandler(new IssuerAuthorizationResponseHandlers.Success(issuer))
                            .errorResponseHandler(new IssuerAuthorizationResponseHandlers.Failure(issuer))
                    )
                    .clientAuthentication(clientAuthentication ->
                        clientAuthentication
                            .authenticationConverters(converters ->
                                converters.add(0, new PublicClientRefreshTokenAuthentication.Converter("/oauth2/token", "/oauth2/revoke"))
                            )
                            .authenticationProviders(providers ->
                                providers.add(0, new PublicClientRefreshTokenAuthentication.Provider(registeredClientRepository))
                            )
                    )
                    .clientRegistrationEndpoint(registration ->
                        registration
                            .openRegistrationAllowed(true)
                            .authenticationProviders(providers -> providers.forEach(provider -> configureRegistration(provider, policy)))
                    )
                    .authorizationServerMetadataEndpoint(metadata ->
                        metadata.authorizationServerMetadataCustomizer(builder ->
                            builder
                                .scopes(scopes -> {
                                    scopes.clear();
                                    scopes.addAll(McpScopes.ALL);
                                })
                                .grantTypes(grantTypes -> {
                                    grantTypes.clear();
                                    grantTypes.add(AuthorizationGrantType.AUTHORIZATION_CODE.getValue());
                                    grantTypes.add(AuthorizationGrantType.REFRESH_TOKEN.getValue());
                                })
                                .tokenEndpointAuthenticationMethods(methods -> {
                                    methods.clear();
                                    methods.addAll(List.of("none", "client_secret_basic", "client_secret_post"));
                                })
                                .tokenRevocationEndpointAuthenticationMethods(methods -> {
                                    methods.clear();
                                    methods.addAll(List.of("none", "client_secret_basic", "client_secret_post"));
                                })
                                .codeChallengeMethods(methods -> {
                                    methods.clear();
                                    methods.add("S256");
                                })
                                .claim("authorization_response_iss_parameter_supported", true)
                                .claim("client_id_metadata_document_supported", properties.getClientMetadata().isEnabled())
                        )
                    )
            )
            .authorizeHttpRequests(authorize ->
                authorize
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/oauth2/register")
                    .permitAll()
                    .anyRequest()
                    .authenticated()
            )
            // Only used for registration requests that carry an initial access token, which this server does not issue.
            .oauth2ResourceServer(resourceServer ->
                resourceServer.jwt(jwt -> jwt.decoder(mcpJwtDecoder(mcpSigningKey, activeAuthorizationValidator)))
            )
            .cors(cors -> cors.configurationSource(publicCorsConfigurationSource()))
            .exceptionHandling(exceptions ->
                exceptions
                    // A browser on the authorization endpoint signs in first; every other endpoint answers like OAuth.
                    .defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint(LOGIN_PAGE), browserAuthorizationRequest())
                    .defaultAuthenticationEntryPointFor(McpSecurityConfiguration::unauthorizedClient, request -> true)
            )
            .addFilterBefore(
                RateLimitFilter.perAddress(rateLimitService, RATE_LIMITED_PATHS, properties.getRateLimits().getLoadBalancerHops()),
                SecurityContextHolderFilter.class
            )
            .addFilterBefore(
                new ResourceIndicatorFilter(
                    properties.getResource(),
                    Set.of("/oauth2/authorize", "/oauth2/token"),
                    "/oauth2/authorize",
                    registeredClientRepository,
                    issuer
                ),
                SecurityContextHolderFilter.class
            )
            // The authorization endpoint takes the approval of the consent page: a stale session must not send it
            .addFilterAfter(new SignInSessionCredentialsFilter(jdbcTemplate), SecurityContextHolderFilter.class);
        return http.build();
    }

    private static RequestMatcher browserAuthorizationRequest() {
        MediaTypeRequestMatcher html = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        html.setIgnoredMediaTypes(Set.of(MediaType.ALL));
        return new AndRequestMatcher(PathPatternRequestMatcher.withDefaults().matcher("/oauth2/authorize"), html);
    }

    private static void unauthorizedClient(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
        throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"error\":\"invalid_client\",\"error_description\":\"Client authentication failed\"}");
    }

    /** The login and consent pages: a session-based form login, separate from the website's stateless JWT. */
    @Bean
    @Order(2)
    public SecurityFilterChain mcpLoginFilterChain(
        HttpSecurity http,
        UserDetailsService userDetailsService,
        PasswordEncoder passwordEncoder,
        RateLimitService rateLimitService,
        JdbcTemplate jdbcTemplate
    ) {
        // Records the password hash it checks, so the sign-in session is bound to the credentials that passed
        DaoAuthenticationProvider authenticationProvider = SignInSessionCredentialsFilter.authenticationProvider(userDetailsService);
        authenticationProvider.setPasswordEncoder(passwordEncoder);
        // The principal is stored with each authorization, as JSON: keep it a plain login.
        authenticationProvider.setForcePrincipalAsString(true);
        // Not a bean: Spring Boot would also register it as a servlet filter for every request
        SignInSessionCredentialsFilter signInSessionCredentialsFilter = new SignInSessionCredentialsFilter(jdbcTemplate);
        http.securityMatcher(LOGIN_PAGE, CONSENT_PAGE, SIGN_OUT)
            .authenticationManager(new ProviderManager(authenticationProvider))
            .authorizeHttpRequests(authorize -> authorize.requestMatchers(LOGIN_PAGE).permitAll().anyRequest().authenticated())
            .formLogin(form -> form.loginPage(LOGIN_PAGE).permitAll().successHandler(signInSessionCredentialsFilter.successHandler()))
            // The token is in a cookie as well as in the forms, so the website can send it when it signs out
            .csrf(csrf -> csrf.spa())
            .logout(logout ->
                logout
                    .logoutUrl(SIGN_OUT)
                    .invalidateHttpSession(true)
                    .clearAuthentication(true)
                    .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT))
            )
            .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(new LoginUrlAuthenticationEntryPoint(LOGIN_PAGE)))
            .headers(headers ->
                headers
                    .contentSecurityPolicy(csp -> csp.policyDirectives(PAGE_CONTENT_SECURITY_POLICY))
                    .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                    .frameOptions(frameOptions -> frameOptions.deny())
            )
            .addFilterBefore(
                RateLimitFilter.perAddress(rateLimitService, RATE_LIMITED_PAGES, properties.getRateLimits().getLoadBalancerHops()),
                SecurityContextHolderFilter.class
            )
            .addFilterAfter(signInSessionCredentialsFilter, SecurityContextHolderFilter.class);
        return http.build();
    }

    /** {@code /mcp} and its protected resource metadata (RFC 9728). */
    @Bean
    @Order(3)
    public SecurityFilterChain mcpResourceServerFilterChain(
        HttpSecurity http,
        RSAKey mcpSigningKey,
        ActiveAuthorizationValidator activeAuthorizationValidator,
        RateLimitService rateLimitService,
        McpAccessDeniedHandler accessDeniedHandler,
        org.springframework.beans.factory.ObjectProvider<io.github.jhipster.online.mcp.McpToolRegistry> toolRegistry
    ) {
        String path = properties.getPath();
        String resourceMetadataUrl = resourceMetadataUrl();
        BearerTokenAuthenticationEntryPoint bearerEntryPoint = new BearerTokenAuthenticationEntryPoint();
        bearerEntryPoint.setResourceMetadataParameterResolver(request -> resourceMetadataUrl);
        AuthenticationEntryPoint entryPoint = withScopeHint(bearerEntryPoint, toolRegistry);
        http.securityMatcher(path, path + "/**", PROTECTED_RESOURCE_METADATA_PATH + "/**")
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(mcpCorsConfigurationSource(path)))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(authorize ->
                authorize
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    .requestMatchers(PROTECTED_RESOURCE_METADATA_PATH + "/**")
                    .permitAll()
                    .anyRequest()
                    .authenticated()
            )
            .oauth2ResourceServer(resourceServer ->
                resourceServer
                    .jwt(jwt -> jwt.decoder(mcpJwtDecoder(mcpSigningKey, activeAuthorizationValidator)))
                    .authenticationEntryPoint(entryPoint)
                    .accessDeniedHandler(accessDeniedHandler)
                    .protectedResourceMetadata(metadata ->
                        metadata.protectedResourceMetadataCustomizer(builder ->
                            builder
                                .resource(properties.getResource())
                                .authorizationServers(servers -> {
                                    servers.clear();
                                    servers.add(properties.getIssuer());
                                })
                                .scopes(scopes -> {
                                    scopes.clear();
                                    scopes.addAll(McpScopes.ALL);
                                })
                                .resourceName("JHipster Online")
                                .tlsClientCertificateBoundAccessTokens(false)
                        )
                    )
            )
            .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint).accessDeniedHandler(accessDeniedHandler))
            .addFilterAfter(RateLimitFilter.perUser(rateLimitService), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /**
     * Adds {@code scope="..."} to the 401 challenge (MCP authorization, scope selection): the scopes of the tools this
     * server offers, so a client does not ask for scopes no offered tool uses (such as app:generate while generation is
     * off). A call that needs more answers 403 insufficient_scope with the scopes to add.
     */
    private static AuthenticationEntryPoint withScopeHint(
        AuthenticationEntryPoint delegate,
        org.springframework.beans.factory.ObjectProvider<io.github.jhipster.online.mcp.McpToolRegistry> toolRegistry
    ) {
        return (request, response, exception) -> {
            delegate.commence(request, response, exception);
            String challenge = response.getHeader(HttpHeaders.WWW_AUTHENTICATE);
            io.github.jhipster.online.mcp.McpToolRegistry registry = toolRegistry.getIfAvailable();
            if (challenge == null || challenge.contains("scope=") || registry == null || response.isCommitted()) {
                return;
            }
            java.util.Set<String> used = new java.util.HashSet<>();
            registry.all().forEach(tool -> {
                try {
                    used.addAll(tool.requiredScopes(java.util.Map.of()));
                } catch (IllegalArgumentException e) {
                    used.addAll(tool.requiredScopes());
                }
            });
            String scopes = McpScopes.ALL.stream().filter(used::contains).collect(java.util.stream.Collectors.joining(" "));
            if (!scopes.isEmpty()) {
                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge + ", scope=\"" + scopes + "\"");
            }
        };
    }

    @Bean
    public McpAccessDeniedHandler mcpAccessDeniedHandler() {
        return new McpAccessDeniedHandler(resourceMetadataUrl());
    }

    /** Where clients find the protected resource metadata of {@code /mcp} (RFC 9728). */
    private String resourceMetadataUrl() {
        return properties.getIssuer() + PROTECTED_RESOURCE_METADATA_PATH + properties.getPath();
    }

    /**
     * Decodes MCP access tokens: RS256 with the MCP key, this issuer, the MCP resource as audience, an authorization
     * that was not revoked. Deliberately not a bean, so the website keeps its own decoder.
     */
    private JwtDecoder mcpJwtDecoder(RSAKey mcpSigningKey, ActiveAuthorizationValidator activeAuthorizationValidator) {
        NimbusJwtDecoder decoder;
        try {
            decoder = NimbusJwtDecoder.withPublicKey(mcpSigningKey.toRSAPublicKey()).signatureAlgorithm(SignatureAlgorithm.RS256).build();
        } catch (JOSEException e) {
            throw new IllegalStateException("The MCP signing key is not a valid RSA key", e);
        }
        OAuth2TokenValidator<Jwt> audience = new JwtClaimValidator<List<String>>(
            "aud",
            aud -> aud != null && aud.contains(properties.getResource())
        );
        decoder.setJwtValidator(
            new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.getIssuer()),
                audience,
                activeAuthorizationValidator
            )
        );
        return decoder;
    }

    /**
     * CORS on {@code /mcp}: only the allowed origins (the issuer's and {@code application.mcp.allowed-origins}), like
     * the transport's Origin check. Its protected resource metadata stays readable from any origin.
     */
    private CorsConfigurationSource mcpCorsConfigurationSource(String path) {
        // Scheme and host are case-insensitive: match in lower case, also against the port-wildcard patterns.
        CorsConfiguration mcp = new CorsConfiguration(corsConfiguration()) {
            @Override
            public String checkOrigin(String origin) {
                return origin != null && super.checkOrigin(origin.toLowerCase(java.util.Locale.ROOT)) != null ? origin : null;
            }
        };
        mcp.setAllowedOriginPatterns(null);
        mcp.setAllowedOrigins(null);
        for (String origin : properties.mcpAllowedOrigins()) {
            if (origin.endsWith(":*")) {
                mcp.addAllowedOriginPattern(origin.substring(0, origin.length() - 2) + ":[*]");
                mcp.addAllowedOrigin(origin.substring(0, origin.length() - 2));
            } else {
                mcp.addAllowedOrigin(origin);
            }
        }
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(path, mcp);
        source.registerCorsConfiguration(path + "/**", mcp);
        source.registerCorsConfiguration("/**", corsConfiguration());
        return source;
    }

    /** MCP clients that run in a browser call these endpoints with fetch; they send no cookies. */
    private static CorsConfigurationSource publicCorsConfigurationSource() {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", corsConfiguration());
        return source;
    }

    private static CorsConfiguration corsConfiguration() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.addAllowedOriginPattern("*");
        configuration.setAllowedMethods(List.of("GET", "POST", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(
            List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                "Mcp-Session-Id",
                "Mcp-Protocol-Version",
                "Mcp-Method",
                "Mcp-Name",
                "Last-Event-ID"
            )
        );
        configuration.setExposedHeaders(List.of("WWW-Authenticate", "Mcp-Session-Id", "Retry-After"));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(3600L);
        return configuration;
    }

    /** The Deny button of the consent page sends {@value #CONSENT_ACTION}=deny: grant nothing, forget the earlier consent. */
    /**
     * Without a scope the consent page has nothing to approve, and Allow would come back as access_denied: tell the
     * client what is wrong instead. Clients that follow the MCP specification send the scopes of the resource metadata.
     */
    private static void requireScope(OAuth2AuthorizationCodeRequestAuthenticationContext context) {
        OAuth2AuthorizationCodeRequestAuthenticationToken request = context.getAuthentication();
        if (request.getScopes().isEmpty()) {
            OAuth2AuthorizationCodeRequestAuthenticationToken errorRequest = request;
            Set<String> registered = context.getRegisteredClient().getRedirectUris();
            if (StringUtils.isBlank(request.getRedirectUri()) && registered.size() == 1) {
                // The validator before this one allowed the omitted redirect_uri because the client registered only
                // one: the error goes there, with the state, like any other authorization error
                errorRequest = new OAuth2AuthorizationCodeRequestAuthenticationToken(
                    request.getAuthorizationUri(),
                    request.getClientId(),
                    (org.springframework.security.core.Authentication) request.getPrincipal(),
                    registered.iterator().next(),
                    request.getState(),
                    request.getScopes(),
                    request.getAdditionalParameters()
                );
            }
            throw new OAuth2AuthorizationCodeRequestAuthenticationException(
                new OAuth2Error(
                    OAuth2ErrorCodes.INVALID_SCOPE,
                    "OAuth 2.0 Parameter: scope is required, see the scopes_supported of the protected resource metadata",
                    null
                ),
                errorRequest
            );
        }
    }

    private static void configureConsent(Object provider) {
        if (provider instanceof OAuth2AuthorizationConsentAuthenticationProvider consentProvider) {
            consentProvider.setAuthorizationConsentCustomizer(context -> {
                OAuth2AuthorizationConsentAuthenticationToken consent = context.getAuthentication();
                if ("deny".equals(consent.getAdditionalParameters().get(CONSENT_ACTION))) {
                    context.getAuthorizationConsent().authorities(Set::clear);
                }
            });
        }
    }

    /** Dynamic client registration: validate the metadata, then apply {@link McpClientPolicy}. */
    private static void configureRegistration(Object provider, McpClientPolicy policy) {
        if (!(provider instanceof OAuth2ClientRegistrationAuthenticationProvider registrationProvider)) {
            return;
        }
        Consumer<OAuth2ClientRegistrationAuthenticationContext> metadataValidator = context -> {
            OAuth2ClientRegistration registration = context
                .<OAuth2ClientRegistrationAuthenticationToken>getAuthentication()
                .getClientRegistration();
            String error = McpClientPolicy.checkMetadata(
                registration.getRedirectUris(),
                registration.getTokenEndpointAuthenticationMethod(),
                registration.getGrantTypes(),
                registration.getResponseTypes(),
                registration.getClientName()
            );
            if (error != null) {
                String code =
                    error.startsWith("redirect_uri") || error.contains("redirect_uri") ? "invalid_redirect_uri" : "invalid_client_metadata";
                throw new OAuth2AuthenticationException(new OAuth2Error(code, error, null));
            }
        };
        // The default scope validator refuses any scope at registration; McpClientPolicy keeps the MCP scopes instead.
        registrationProvider.setAuthenticationValidator(
            OAuth2ClientRegistrationAuthenticationValidator.DEFAULT_REDIRECT_URI_VALIDATOR.andThen(
                OAuth2ClientRegistrationAuthenticationValidator.DEFAULT_JWK_SET_URI_VALIDATOR
            ).andThen(metadataValidator)
        );
        OAuth2ClientRegistrationRegisteredClientConverter converter = new OAuth2ClientRegistrationRegisteredClientConverter();
        registrationProvider.setRegisteredClientConverter(registration -> policy.apply(converter.convert(registration)));
    }
}
