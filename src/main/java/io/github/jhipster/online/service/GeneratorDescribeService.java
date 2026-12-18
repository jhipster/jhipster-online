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
import io.github.jhipster.online.service.JHipsterService.CapturedRun;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The options of a generator, as {@code jhipster describe <generator> --json} prints them. Each
 * generator is described once and kept in memory: the answer only changes with the generator
 * version, which changes only with a new deployment.
 */
@Service
public class GeneratorDescribeService {

    private static final Logger log = LoggerFactory.getLogger(GeneratorDescribeService.class);

    public static final String DEFAULT_GENERATOR = "app";

    private static final Pattern GENERATOR_NAME = Pattern.compile("^[a-z][a-z0-9-]{0,39}(:[a-z][a-z0-9-]{0,39})?$");

    private static final long QUEUE_WAIT_SECONDS = 20;

    private static final long TIMEOUT_SECONDS = 60;

    private static final int MAX_OUTPUT_CHARS = 1024 * 1024;

    /**
     * At most this many generators are kept, so arbitrary names cannot fill the memory: with descriptions of up to
     * {@link #MAX_OUTPUT_CHARS} characters, the cache stays within a few tens of megabytes.
     */
    private static final int MAX_CACHED = 16;

    /** The fields of a config entry that help an agent; the rest (prompts, derived properties) is left out. */
    private static final List<String> CONFIG_FIELDS = List.of("name", "description", "type", "choices", "default", "cliOption", "scope");

    private final JHipsterService jHipsterService;

    private final ApplicationProperties applicationProperties;

    private final ObjectMapper objectMapper;

    private final Map<String, Description> cache = new ConcurrentHashMap<>();

    public GeneratorDescribeService(
        JHipsterService jHipsterService,
        ApplicationProperties applicationProperties,
        ObjectMapper objectMapper
    ) {
        this.jHipsterService = jHipsterService;
        this.applicationProperties = applicationProperties;
        this.objectMapper = objectMapper;
    }

    /** A generator's description: what it does and its options. */
    public record Description(String generator, String description, List<Map<String, Object>> configs) {
        public Optional<Map<String, Object>> config(String name) {
            return configs
                .stream()
                .filter(config -> name.equals(config.get("name")))
                .findFirst();
        }
    }

    public static boolean isValidGeneratorName(String generator) {
        return generator != null && GENERATOR_NAME.matcher(generator).matches();
    }

    /** The cached description, if this generator was already described. */
    public Optional<Description> cached(String generator) {
        return Optional.ofNullable(cache.get(generator));
    }

    /**
     * Describes a generator, running the generator the first time.
     *
     * @throws IllegalArgumentException for a name that is not a generator
     * @throws IOException when the generator cannot run
     */
    public Description describe(String generator) throws IOException {
        if (!isValidGeneratorName(generator)) {
            throw new IllegalArgumentException("'" + generator + "' is not a generator name.");
        }
        Description cachedDescription = cache.get(generator);
        if (cachedDescription != null) {
            return cachedDescription;
        }
        Description description = run(generator);
        // The size check and the insertion under one lock, so concurrent callers cannot go past MAX_CACHED; the
        // generator runs outside it
        synchronized (cache) {
            if (cache.size() < MAX_CACHED) {
                cache.putIfAbsent(generator, description);
            }
        }
        return description;
    }

    private Description run(String generator) throws IOException {
        File workingDir = new File(applicationProperties.getTmpFolder(), "jhipster/describe/" + UUID.randomUUID());
        FileUtils.forceMkdir(workingDir);
        try {
            CapturedRun run = jHipsterService.runCaptured(
                workingDir,
                QUEUE_WAIT_SECONDS,
                TIMEOUT_SECONDS,
                MAX_OUTPUT_CHARS,
                "describe",
                generator,
                "--json"
            );
            if (run.timedOut()) {
                throw new IOException("jhipster describe took longer than " + TIMEOUT_SECONDS + " seconds");
            }
            JsonNode root = parseJson(run.output());
            if (run.exitCode() != 0 || root == null || !root.path("configs").isArray()) {
                log.info("jhipster describe {} failed with exit code {}", generator, run.exitCode());
                if (!run.output().contains("Generator " + generator + " not found")) {
                    // Any other failure (the generator did not start, or printed no description) is not about the name.
                    throw new IOException("jhipster describe " + generator + " failed with exit code " + run.exitCode());
                }
                throw new IllegalArgumentException(
                    "JHipster has no generator named '" + generator + "'. Leave the generator out to describe the application options."
                );
            }
            List<Map<String, Object>> configs = new ArrayList<>();
            for (JsonNode config : root.path("configs")) {
                Map<String, Object> entry = new LinkedHashMap<>();
                for (String field : CONFIG_FIELDS) {
                    if (config.has(field) && !config.get(field).isNull()) {
                        entry.put(field, objectMapper.treeToValue(config.get(field), Object.class));
                    }
                }
                configs.add(entry);
            }
            return new Description(generator, root.path("description").asString(""), List.copyOf(configs));
        } finally {
            FileUtils.deleteQuietly(workingDir);
        }
    }

    /** The JSON object in the output, which may follow the JHipster banner. */
    private JsonNode parseJson(String output) {
        int start = output.indexOf("\n{");
        String json = output.startsWith("{") ? output : start >= 0 ? output.substring(start + 1) : null;
        if (json == null) {
            return null;
        }
        int end = json.lastIndexOf('}');
        if (end < 0) {
            return null;
        }
        try {
            return objectMapper.readTree(json.substring(0, end + 1));
        } catch (JacksonException e) {
            log.debug("jhipster describe printed no JSON", e);
            return null;
        }
    }
}
