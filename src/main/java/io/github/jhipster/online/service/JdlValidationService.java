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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks JDL with the generator's own parser: {@code jhipster jdl app.jdl --json-only} in an empty
 * folder, deleted afterwards. {@code --json-only} writes only {@code .yo-rc.json} and
 * {@code .jhipster/*.json}, which are read back to report the applications and entities found.
 */
@Service
public class JdlValidationService {

    private static final Logger log = LoggerFactory.getLogger(JdlValidationService.class);

    /** Largest JDL accepted, in UTF-8 bytes. */
    public static final int MAX_JDL_BYTES = 256 * 1024;

    private static final long QUEUE_WAIT_SECONDS = 20;

    private static final long TIMEOUT_SECONDS = 60;

    private static final int MAX_OUTPUT_CHARS = 64 * 1024;

    private static final int MAX_MESSAGES = 50;

    /** An application block, once comments are removed: not inside braces of a relationship ({@code A{application}}). */
    private static final Pattern APPLICATION_BLOCK = Pattern.compile("(?<![\\w{,.])application\\s*\\{");

    private static final Pattern COMMENTS = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    /** Warnings that mean the generator would not use a value as written: reported as errors. */
    private static final List<String> WARNINGS_AS_ERRORS = List.of("isn't a JHipster value");

    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[ -/]*[@-~]");

    private static final Pattern ERROR_LINE = Pattern.compile("^ERROR!\\s+(?:ERROR!\\s+)?(.*)$");

    private static final Pattern WARNING_LINE = Pattern.compile("^WARNING!\\s+(.*)$");

    private static final Pattern NODE_ERROR_LINE = Pattern.compile("^(?:[A-Za-z]*Error): (.*)$");

    /**
     * Without an {@code application} block, the generator needs an existing application to attach
     * entities to; this placeholder plays that part and is never reported.
     */
    private static final String PLACEHOLDER_YO_RC =
        "{\"generator-jhipster\":{\"baseName\":\"jdlValidation\",\"applicationType\":\"monolith\"," +
        "\"packageName\":\"com.example.validation\",\"authenticationType\":\"jwt\",\"databaseType\":\"sql\"," +
        "\"prodDatabaseType\":\"postgresql\",\"devDatabaseType\":\"h2Disk\",\"buildTool\":\"maven\"," +
        "\"clientFramework\":\"angular\"}}";

    private final JHipsterService jHipsterService;

    private final ApplicationProperties applicationProperties;

    private final ObjectMapper objectMapper;

    public JdlValidationService(JHipsterService jHipsterService, ApplicationProperties applicationProperties, ObjectMapper objectMapper) {
        this.jHipsterService = jHipsterService;
        this.applicationProperties = applicationProperties;
        this.objectMapper = objectMapper;
    }

    public record Application(String baseName, String applicationType, List<String> entities) {}

    public record Result(
        boolean valid,
        List<String> errors,
        List<String> warnings,
        List<Application> applications,
        List<String> entities
    ) {}

    /**
     * Validates the JDL.
     *
     * @throws IllegalArgumentException when the JDL is empty or too large
     * @throws IOException when the generator cannot run (busy, timeout, I/O)
     */
    public Result validate(String jdl) throws IOException {
        checkSize(jdl);
        File workingDir = new File(applicationProperties.getTmpFolder(), "jhipster/jdl-validation/" + UUID.randomUUID());
        FileUtils.forceMkdir(workingDir);
        try {
            Path root = workingDir.toPath().toRealPath();
            Files.writeString(root.resolve("app.jdl"), jdl, StandardCharsets.UTF_8);
            boolean placeholder = !hasApplicationBlock(jdl);
            if (placeholder) {
                Files.writeString(root.resolve(".yo-rc.json"), PLACEHOLDER_YO_RC, StandardCharsets.UTF_8);
            }
            CapturedRun run = jHipsterService.runCaptured(
                workingDir,
                QUEUE_WAIT_SECONDS,
                TIMEOUT_SECONDS,
                MAX_OUTPUT_CHARS,
                "jdl",
                "app.jdl",
                "--json-only",
                "--ignore-deployments",
                "--skip-install",
                "--skip-git",
                "--skip-checks",
                "--disable-blueprints",
                "--force"
            );
            if (run.timedOut()) {
                throw new IOException("The JDL check took longer than " + TIMEOUT_SECONDS + " seconds");
            }
            String output = clean(run.output(), root);
            List<String> errors = new ArrayList<>(matches(output, ERROR_LINE));
            errors.removeIf(
                line -> line.startsWith("An error occured while running") || line.startsWith("An error occurred while running")
            );
            List<String> warnings = matches(output, WARNING_LINE);
            for (String warning : List.copyOf(warnings)) {
                if (WARNINGS_AS_ERRORS.stream().anyMatch(warning::contains)) {
                    warnings.remove(warning);
                    errors.add(warning);
                }
            }
            if (run.exitCode() != 0 || !errors.isEmpty()) {
                if (errors.isEmpty()) {
                    errors.addAll(matches(output, NODE_ERROR_LINE));
                }
                if (errors.isEmpty()) {
                    errors.add("The generator rejected the JDL (exit code " + run.exitCode() + ") without an error message.");
                }
                return new Result(false, errors, warnings, List.of(), List.of());
            }
            List<Application> applications = new ArrayList<>();
            Set<String> entities = new TreeSet<>();
            try (Stream<Path> files = Files.walk(root, 2)) {
                for (Path yoRc : files
                    .filter(path -> path.getFileName().toString().equals(".yo-rc.json"))
                    .sorted()
                    .toList()) {
                    List<String> appEntities = entityNames(yoRc.getParent().resolve(".jhipster"));
                    entities.addAll(appEntities);
                    if (!placeholder) {
                        JsonNode config = objectMapper.readTree(yoRc.toFile()).path("generator-jhipster");
                        if (config.has("baseName")) {
                            applications.add(
                                new Application(
                                    config.path("baseName").asString(),
                                    config.path("applicationType").asString("monolith"),
                                    appEntities
                                )
                            );
                        }
                    }
                }
            }
            return new Result(true, List.of(), warnings, applications, List.copyOf(entities));
        } finally {
            try {
                FileUtils.deleteDirectory(workingDir);
            } catch (IOException e) {
                log.warn("Could not delete the JDL validation folder {}", workingDir, e);
            }
        }
    }

    static boolean hasApplicationBlock(String jdl) {
        return APPLICATION_BLOCK.matcher(COMMENTS.matcher(jdl).replaceAll(" ")).find();
    }

    public static void checkSize(String jdl) {
        if (jdl == null || jdl.isBlank()) {
            throw new IllegalArgumentException("The JDL is empty.");
        }
        if (jdl.getBytes(StandardCharsets.UTF_8).length > MAX_JDL_BYTES) {
            throw new IllegalArgumentException("The JDL is larger than " + MAX_JDL_BYTES / 1024 + " KB.");
        }
    }

    private static List<String> entityNames(Path jhipsterDir) throws IOException {
        if (!Files.isDirectory(jhipsterDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(jhipsterDir)) {
            return files
                .map(path -> path.getFileName().toString())
                .filter(name -> name.endsWith(".json"))
                .map(name -> name.substring(0, name.length() - ".json".length()))
                .sorted()
                .toList();
        }
    }

    /** Removes colors and the server's paths, so the output can be shown to the caller. */
    private static String clean(String output, Path root) {
        String text = ANSI.matcher(output).replaceAll("");
        text = text.replace(root.toString() + File.separator, "").replace(root.toString(), ".");
        return text;
    }

    private static List<String> matches(String output, Pattern pattern) {
        Set<String> found = new LinkedHashSet<>();
        for (String line : output.split("\\R")) {
            Matcher matcher = pattern.matcher(line.strip());
            if (matcher.matches() && !matcher.group(1).isBlank()) {
                found.add(matcher.group(1).strip());
                if (found.size() >= MAX_MESSAGES) {
                    break;
                }
            }
        }
        return new ArrayList<>(found);
    }
}
