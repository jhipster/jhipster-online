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

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.jhipster.online.config.ApplicationProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ExecutionException;
import org.springframework.stereotype.Service;

/**
 * Rate limits for the MCP endpoint and the authorization server.
 * <p>
 * Request rates use token buckets kept in memory, so with several instances each one applies the limit on its own.
 * Task quotas count rows of the {@code generation_task} table, so they hold across instances.
 */
@Service
public class RateLimitService {

    private final ApplicationProperties.Mcp.RateLimits properties;

    private final GenerationTaskService generationTaskService;

    private final Cache<String, Bucket> buckets = CacheBuilder.newBuilder()
        .maximumSize(100_000)
        .expireAfterAccess(Duration.ofMinutes(10))
        .build();

    public RateLimitService(ApplicationProperties applicationProperties, GenerationTaskService generationTaskService) {
        this.properties = applicationProperties.getMcp().getRateLimits();
        this.generationTaskService = generationTaskService;
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /** One MCP request from this user. */
    public void consumeMcpRequest(String userLogin) {
        consume("mcp:" + userLogin, properties.getMcpRequestsPerMinute(), "Too many MCP requests");
    }

    /** One request to an authorization server endpoint from this address. */
    public void consumeAuthorizationRequest(String remoteAddress) {
        consume("as:" + remoteAddress, properties.getAuthorizationRequestsPerMinute(), "Too many authorization requests");
    }

    /** One tool call that runs the generator (validation, preview) from this user. */
    public void consumeGeneratorCall(String userLogin) {
        consume("gen:" + userLogin, properties.getGeneratorCallsPerMinute(), "Too many generator calls");
    }

    /** Checks that this user may start one more long-running task. */
    public void checkNewTask(String userLogin) {
        if (!properties.isEnabled()) {
            return;
        }
        if (generationTaskService.countActiveTasks(userLogin) >= properties.getRunningTasks()) {
            throw new RateLimitExceededException(
                "You already have " + properties.getRunningTasks() + " task(s) running; wait for it to finish",
                Duration.ofSeconds(30)
            );
        }
        Instant now = Instant.now();
        if (generationTaskService.countTasksSince(userLogin, now.minus(1, ChronoUnit.HOURS)) >= properties.getTasksPerHour()) {
            throw new RateLimitExceededException(
                "You have reached " + properties.getTasksPerHour() + " tasks per hour",
                Duration.ofMinutes(10)
            );
        }
        if (generationTaskService.countTasksSince(userLogin, now.minus(1, ChronoUnit.DAYS)) >= properties.getTasksPerDay()) {
            throw new RateLimitExceededException("You have reached " + properties.getTasksPerDay() + " tasks per day", Duration.ofHours(1));
        }
    }

    private void consume(String key, int perMinute, String message) {
        if (!properties.isEnabled()) {
            return;
        }
        Bucket bucket;
        try {
            bucket = buckets.get(key, () ->
                Bucket.builder()
                    .addLimit(limit -> limit.capacity(perMinute).refillGreedy(perMinute, Duration.ofMinutes(1)))
                    .build()
            );
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            throw new RateLimitExceededException(message, Duration.ofNanos(probe.getNanosToWaitForRefill()));
        }
    }

    /** A rate limit was reached. */
    public static class RateLimitExceededException extends RuntimeException {

        private final Duration retryAfter;

        public RateLimitExceededException(String message, Duration retryAfter) {
            super(message);
            this.retryAfter = retryAfter;
        }

        /** Whole seconds to wait, at least one. */
        public long getRetryAfterSeconds() {
            return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
        }
    }
}
