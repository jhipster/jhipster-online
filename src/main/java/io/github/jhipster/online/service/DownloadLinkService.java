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

package io.github.jhipster.online.service;

import io.github.jhipster.online.config.ApplicationProperties;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import tech.jhipster.config.JHipsterConstants;

/**
 * Short-lived download links for applications generated through MCP. A link names the task and carries an
 * expiry and an HMAC over the task id, the task owner and the expiry, so it cannot be forged or extended,
 * and the zip bytes never travel in an MCP result.
 */
@Service
public class DownloadLinkService {

    private static final Logger log = LoggerFactory.getLogger(DownloadLinkService.class);

    public static final String PATH = "/api/mcp/downloads/";

    private final ApplicationProperties applicationProperties;

    private final byte[] key;

    private final Clock clock;

    @Autowired
    public DownloadLinkService(ApplicationProperties applicationProperties, Environment environment) {
        this(applicationProperties, environment, Clock.systemUTC());
    }

    DownloadLinkService(ApplicationProperties applicationProperties, Environment environment, Clock clock) {
        this.applicationProperties = applicationProperties;
        this.clock = clock;
        this.key = key(applicationProperties.getMcp(), environment);
    }

    /**
     * The HMAC key of download links. In production, with generation on, it must be configured: a key made at
     * startup would break every link on restart and on any other instance, so the application refuses to start
     * without one. With generation off no link is ever made, and a per-process key is enough.
     */
    static byte[] key(ApplicationProperties.Mcp properties, Environment environment) {
        String configured = properties.getDownloadKey();
        if (configured != null && !configured.isBlank()) {
            return configured.getBytes(StandardCharsets.UTF_8);
        }
        if (properties.isGenerationEnabled() && environment.acceptsProfiles(Profiles.of(JHipsterConstants.SPRING_PROFILE_PRODUCTION))) {
            throw new IllegalStateException(
                "application.mcp.download-key (environment variable MCP_DOWNLOAD_KEY) must be set in production when " +
                    "MCP generation is enabled: a secret, the same on every instance. Generate one with: openssl rand -base64 32"
            );
        }
        log.warn("application.mcp.download-key is not set: download links are signed with a per-process key");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }

    public record Link(String url, Instant expiresAt) {}

    public Link create(String taskId, String userLogin) {
        Instant expiresAt = clock.instant().plus(applicationProperties.getMcp().getDownloadTimeToLive());
        long expires = expiresAt.getEpochSecond();
        String url =
            applicationProperties.getMcp().getIssuer() +
            PATH +
            taskId +
            "?expires=" +
            expires +
            "&signature=" +
            sign(taskId, userLogin, expires);
        return new Link(url, Instant.ofEpochSecond(expires));
    }

    /** Whether the link parameters are authentic for this task and owner, and not expired. */
    public boolean verify(String taskId, String userLogin, long expires, String signature) {
        if (taskId == null || userLogin == null || signature == null || clock.instant().getEpochSecond() > expires) {
            return false;
        }
        byte[] expected = sign(taskId, userLogin, expires).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.US_ASCII));
    }

    private String sign(String taskId, String userLogin, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] digest = mac.doFinal((taskId + "\n" + userLogin + "\n" + expires).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
