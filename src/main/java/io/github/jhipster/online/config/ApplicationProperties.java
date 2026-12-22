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

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties specific to Jhonline.
 * <p>
 * Properties are configured in the application.yml file.
 * See {@link io.github.jhipster.config.JHipsterProperties} for a good example.
 */
@ConfigurationProperties(prefix = "application", ignoreUnknownFields = false)
public class ApplicationProperties {

    private JhipsterCmd jhipsterCmd = new JhipsterCmd();

    private final Github github = new Github();

    private final Gitlab gitlab = new Gitlab();

    private final Mail mail = new Mail();

    private final Liquibase liquibase = new Liquibase();

    private final Mcp mcp = new Mcp();

    private String tmpFolder = System.getProperty("java.io.tmpdir");

    public JhipsterCmd getJhipsterCmd() {
        return jhipsterCmd;
    }

    public void setJhipsterCmd(JhipsterCmd jhipsterCmd) {
        this.jhipsterCmd = jhipsterCmd;
    }

    public String getTmpFolder() {
        return tmpFolder;
    }

    public void setTmpFolder(String tmpFolder) {
        this.tmpFolder = tmpFolder;
    }

    public Github getGithub() {
        return github;
    }

    public Gitlab getGitlab() {
        return gitlab;
    }

    public Mcp getMcp() {
        return mcp;
    }

    public Liquibase getLiquibase() {
        return liquibase;
    }

    public Mail getMail() {
        return mail;
    }

    public static class JhipsterCmd {

        private String cmd = "jhipster";
        private Integer timeout = 120;
        private String nodeCmd = "node";

        /** Generator processes allowed to run at once on this instance. */
        private int maxConcurrent = 2;

        /** Generations allowed to wait for a free generator; more are refused as busy. */
        private int maxQueue = 20;

        /** Longest wait for a free generator, in seconds. */
        private int queueTimeout = 600;

        /** Heap cap of a generator process, in MB (Node.js --max-old-space-size). */
        private int maxHeapMb = 1024;

        public int getMaxConcurrent() {
            return maxConcurrent;
        }

        public void setMaxConcurrent(int maxConcurrent) {
            this.maxConcurrent = maxConcurrent;
        }

        public int getMaxQueue() {
            return maxQueue;
        }

        public void setMaxQueue(int maxQueue) {
            this.maxQueue = maxQueue;
        }

        public int getQueueTimeout() {
            return queueTimeout;
        }

        public void setQueueTimeout(int queueTimeout) {
            this.queueTimeout = queueTimeout;
        }

        public int getMaxHeapMb() {
            return maxHeapMb;
        }

        public void setMaxHeapMb(int maxHeapMb) {
            this.maxHeapMb = maxHeapMb;
        }

        public String getCmd() {
            return cmd;
        }

        public void setCmd(String cmd) {
            this.cmd = cmd;
        }

        public Integer getTimeout() {
            return timeout;
        }

        public void setTimeout(Integer timeout) {
            this.timeout = timeout;
        }

        public String getNodeCmd() {
            return nodeCmd;
        }

        public void setNodeCmd(String nodeCmd) {
            this.nodeCmd = nodeCmd;
        }
    }

    public static class Github {

        private String clientId;
        private String clientSecret;
        private String host = "https://github.com";

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getClientSecret() {
            return clientSecret;
        }

        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
        }

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }
    }

    public static class Gitlab {

        private String clientId;
        private String clientSecret;
        private String host = "https://gitlab.com";
        private String redirectUri;

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getClientSecret() {
            return clientSecret;
        }

        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
        }

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public String getRedirectUri() {
            return redirectUri;
        }

        public void setRedirectUri(String redirectUri) {
            this.redirectUri = redirectUri;
        }
    }

    public static class Mail {

        private boolean enable;

        public void setEnable(boolean enable) {
            this.enable = enable;
        }

        public boolean isEnable() {
            return enable;
        }
    }

    public static class Liquibase {

        private Boolean asyncStart = true;

        public Boolean getAsyncStart() {
            return asyncStart;
        }

        public void setAsyncStart(Boolean asyncStart) {
            this.asyncStart = asyncStart;
        }
    }

    /**
     * The MCP endpoint and the OAuth 2.1 authorization server that issues its access tokens.
     */
    public static class Mcp {

        /** Issuer of the authorization server: the public base URL of JHipster Online, without a trailing slash. */
        private String issuer = "http://localhost:8080";

        /** Whether a non-blank issuer was configured, rather than the development default above. */
        private boolean issuerConfigured;

        /** Path of the MCP endpoint; its canonical URI (issuer + path) is the only accepted token audience. */
        private String path = "/mcp";

        /**
         * PKCS#8 PEM RSA private key that signs the MCP access tokens. Must be the same on every instance. When empty,
         * a key is generated at startup, so tokens do not survive a restart: development only.
         */
        private String signingKey;

        private Duration accessTokenTimeToLive = Duration.ofHours(1);

        private Duration refreshTokenTimeToLive = Duration.ofDays(30);

        private final ClientMetadata clientMetadata = new ClientMetadata();

        private final RateLimits rateLimits = new RateLimits();

        private final Docs docs = new Docs();

        /**
         * Browser origins (such as {@code https://app.example}) allowed to call {@code /mcp}, on top of the issuer's own
         * origin. A request with any other Origin header is refused (DNS rebinding protection); requests without an
         * Origin header, as non-browser clients send them, are not affected. A trailing {@code :*} allows any port.
         */
        private java.util.List<String> allowedOrigins = new java.util.ArrayList<>();

        public java.util.List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(java.util.List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }

        /** Every origin allowed on {@code /mcp}: the issuer's own, then the configured ones. */
        public java.util.List<String> mcpAllowedOrigins() {
            java.util.List<String> origins = new java.util.ArrayList<>();
            java.net.URI issuerUri = java.net.URI.create(issuer);
            // Scheme and host are case-insensitive; the /mcp origin check compares in lower case. A browser leaves out
            // the default port of the scheme in Origin, so the issuer's origin does too.
            String scheme = issuerUri.getScheme().toLowerCase(java.util.Locale.ROOT);
            int port = issuerUri.getPort();
            boolean defaultPort = port == -1 || (scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80);
            String host = issuerUri.getHost() != null ? issuerUri.getHost() : issuerUri.getRawAuthority();
            origins.add((scheme + "://" + host + (defaultPort ? "" : ":" + port)).toLowerCase(java.util.Locale.ROOT));
            allowedOrigins
                .stream()
                .map(origin -> origin.strip().toLowerCase(java.util.Locale.ROOT))
                .filter(origin -> !origin.isEmpty() && !origins.contains(origin))
                .forEach(origins::add);
            return origins;
        }

        /**
         * Whether the MCP tools that run a long generation and write to Git (create_app, apply_jdl_to_repo, add_ci_cd)
         * are offered. Off by default: they should open in production only once generation runs in a separate worker
         * with no network egress.
         */
        private boolean generationEnabled = false;

        /** HMAC key of the download links of generated applications. When empty, a random key is used per process. */
        private String downloadKey;

        /** How long a download link of a generated application stays valid. */
        private Duration downloadTimeToLive = Duration.ofMinutes(10);

        public boolean isGenerationEnabled() {
            return generationEnabled;
        }

        public void setGenerationEnabled(boolean generationEnabled) {
            this.generationEnabled = generationEnabled;
        }

        public String getDownloadKey() {
            return downloadKey;
        }

        public void setDownloadKey(String downloadKey) {
            this.downloadKey = downloadKey;
        }

        public Duration getDownloadTimeToLive() {
            return downloadTimeToLive;
        }

        public void setDownloadTimeToLive(Duration downloadTimeToLive) {
            this.downloadTimeToLive = downloadTimeToLive;
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            // An empty variable (MCP_ISSUER set to nothing) keeps the development default instead of breaking the
            // startup; production refuses to start without a configured issuer (see McpSecurityConfiguration).
            if (issuer == null || issuer.isBlank()) {
                return;
            }
            this.issuer = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
            this.issuerConfigured = true;
        }

        public boolean isIssuerConfigured() {
            return issuerConfigured;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        /** The canonical URI of the MCP endpoint (RFC 8707 resource, token audience). */
        public String getResource() {
            return issuer + path;
        }

        public String getSigningKey() {
            return signingKey;
        }

        public void setSigningKey(String signingKey) {
            this.signingKey = signingKey;
        }

        public Duration getAccessTokenTimeToLive() {
            return accessTokenTimeToLive;
        }

        public void setAccessTokenTimeToLive(Duration accessTokenTimeToLive) {
            this.accessTokenTimeToLive = accessTokenTimeToLive;
        }

        public Duration getRefreshTokenTimeToLive() {
            return refreshTokenTimeToLive;
        }

        public void setRefreshTokenTimeToLive(Duration refreshTokenTimeToLive) {
            this.refreshTokenTimeToLive = refreshTokenTimeToLive;
        }

        public ClientMetadata getClientMetadata() {
            return clientMetadata;
        }

        public RateLimits getRateLimits() {
            return rateLimits;
        }

        public Docs getDocs() {
            return docs;
        }

        /** Search over the JHipster documentation (search_docs), indexed from the documentation site's sitemap. */
        public static class Docs {

            private boolean enabled = true;

            /** The documentation site: its sitemap.xml lists the pages, and only pages on its host are indexed. */
            private String baseUrl = "https://www.jhipster.tech";

            private int maxPages = 600;

            private int maxPageBytes = 1024 * 1024;

            private Duration timeout = Duration.ofSeconds(10);

            /** Pause between two page downloads, to stay gentle with the documentation site. */
            private Duration delay = Duration.ofMillis(200);

            private Duration refreshInterval = Duration.ofHours(24);

            public boolean isEnabled() {
                return enabled;
            }

            public void setEnabled(boolean enabled) {
                this.enabled = enabled;
            }

            public String getBaseUrl() {
                return baseUrl;
            }

            public void setBaseUrl(String baseUrl) {
                this.baseUrl = baseUrl;
            }

            public int getMaxPages() {
                return maxPages;
            }

            public void setMaxPages(int maxPages) {
                this.maxPages = maxPages;
            }

            public int getMaxPageBytes() {
                return maxPageBytes;
            }

            public void setMaxPageBytes(int maxPageBytes) {
                this.maxPageBytes = maxPageBytes;
            }

            public Duration getTimeout() {
                return timeout;
            }

            public void setTimeout(Duration timeout) {
                this.timeout = timeout;
            }

            public Duration getDelay() {
                return delay;
            }

            public void setDelay(Duration delay) {
                this.delay = delay;
            }

            public Duration getRefreshInterval() {
                return refreshInterval;
            }

            public void setRefreshInterval(Duration refreshInterval) {
                this.refreshInterval = refreshInterval;
            }
        }

        /** Client ID Metadata Documents: clients whose client_id is the HTTPS URL of their metadata. */
        public static class ClientMetadata {

            private boolean enabled = true;

            /** Allow http:// and private addresses for metadata URLs. Tests only. */
            private boolean allowInsecure = false;

            private Duration timeout = Duration.ofSeconds(5);

            private int maxBytes = 64 * 1024;

            private Duration cacheTimeToLive = Duration.ofHours(1);

            public boolean isEnabled() {
                return enabled;
            }

            public void setEnabled(boolean enabled) {
                this.enabled = enabled;
            }

            public boolean isAllowInsecure() {
                return allowInsecure;
            }

            public void setAllowInsecure(boolean allowInsecure) {
                this.allowInsecure = allowInsecure;
            }

            public Duration getTimeout() {
                return timeout;
            }

            public void setTimeout(Duration timeout) {
                this.timeout = timeout;
            }

            public int getMaxBytes() {
                return maxBytes;
            }

            public void setMaxBytes(int maxBytes) {
                this.maxBytes = maxBytes;
            }

            public Duration getCacheTimeToLive() {
                return cacheTimeToLive;
            }

            public void setCacheTimeToLive(Duration cacheTimeToLive) {
                this.cacheTimeToLive = cacheTimeToLive;
            }
        }

        /** Per-user and per-IP limits; see RateLimitService. */
        public static class RateLimits {

            private boolean enabled = true;

            /** MCP requests per user and minute. */
            private int mcpRequestsPerMinute = 120;

            /** Uncached generator calls (validate_jdl, describe_options) per user and minute. */
            private int generatorCallsPerMinute = 20;

            /** Long tasks per user: running at once, per hour, per day. */
            private int runningTasks = 1;

            private int tasksPerHour = 10;

            private int tasksPerDay = 30;

            /** Requests to the authorization endpoints (sign-in, consent, authorize, token, register, revoke, introspect) per IP and minute. */
            private int authorizationRequestsPerMinute = 30;

            /**
             * Addresses a load balancer appends to {@code X-Forwarded-For} after the client's and that are not trusted
             * proxies, such as the forwarding rule address of Google App Engine flexible ({@code CLIENT_IP,
             * GLOBAL_FORWARDING_RULE_IP}). The per-address limits skip them: without this, every client would share the
             * load balancer's limit.
             */
            private int loadBalancerHops = 0;

            public int getLoadBalancerHops() {
                return loadBalancerHops;
            }

            public void setLoadBalancerHops(int loadBalancerHops) {
                this.loadBalancerHops = loadBalancerHops;
            }

            public boolean isEnabled() {
                return enabled;
            }

            public void setEnabled(boolean enabled) {
                this.enabled = enabled;
            }

            public int getMcpRequestsPerMinute() {
                return mcpRequestsPerMinute;
            }

            public void setMcpRequestsPerMinute(int mcpRequestsPerMinute) {
                this.mcpRequestsPerMinute = mcpRequestsPerMinute;
            }

            public int getGeneratorCallsPerMinute() {
                return generatorCallsPerMinute;
            }

            public void setGeneratorCallsPerMinute(int generatorCallsPerMinute) {
                this.generatorCallsPerMinute = generatorCallsPerMinute;
            }

            public int getRunningTasks() {
                return runningTasks;
            }

            public void setRunningTasks(int runningTasks) {
                this.runningTasks = runningTasks;
            }

            public int getTasksPerHour() {
                return tasksPerHour;
            }

            public void setTasksPerHour(int tasksPerHour) {
                this.tasksPerHour = tasksPerHour;
            }

            public int getTasksPerDay() {
                return tasksPerDay;
            }

            public void setTasksPerDay(int tasksPerDay) {
                this.tasksPerDay = tasksPerDay;
            }

            public int getAuthorizationRequestsPerMinute() {
                return authorizationRequestsPerMinute;
            }

            public void setAuthorizationRequestsPerMinute(int authorizationRequestsPerMinute) {
                this.authorizationRequestsPerMinute = authorizationRequestsPerMinute;
            }
        }
    }
}
