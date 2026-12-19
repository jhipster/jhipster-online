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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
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

    /** An entity declaration, once comments are removed. */
    /** A line comment, as generator-jhipster 9.5.0's reader removes it before lexing ({@code removeInternalJDLComments}). */
    private static final Pattern LINE_COMMENT = Pattern.compile("//[^\n\r]*");

    /** A directive line, as the same reader removes it after the line comments ({@code filterJDLDirectives}). */
    private static final Pattern DIRECTIVE_LINE = Pattern.compile("(?:^|(?<=[\n\r\u2028\u2029]))#[^\n\r\u2028\u2029]*");

    private static final Pattern ENTITY_DECLARATION = Pattern.compile("(?<![\\w.])entity\\s+[A-Za-z]");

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
        List<String> entities,
        List<EntityModel> models
    ) {
        public Result(boolean valid, List<String> errors, List<String> warnings, List<Application> applications, List<String> entities) {
            this(valid, errors, warnings, applications, entities, List.of());
        }
    }

    /** One entity as the generator understood it. */
    /**
     * @param requiredInverses the inverse (right) sides of relationships declared by other entities that are required
     *     here, as {@code <relationship name>@<other entity, lower case>}
     */
    public record EntityModel(String name, List<Field> fields, List<Relationship> relationships, Set<String> requiredInverses) {
        public EntityModel(String name, List<Field> fields, List<Relationship> relationships) {
            this(name, fields, relationships, Set.of());
        }
    }

    public record Field(String name, String type, boolean required) {}

    /**
     * A relationship from its owning side. {@code otherEntity} is the other entity's name as declared
     * (such as {@code User} for the built-in entity); {@code inverseName} is null when it is unidirectional.
     */
    /**
     * @param required whether this side is required: each entity here has an other entity
     * @param inverseRequired whether the inverse side, in the other entity, is required: each other entity has one here
     */
    public record Relationship(
        String name,
        String type,
        String otherEntity,
        String inverseName,
        boolean required,
        boolean builtIn,
        boolean inverseRequired
    ) {
        public Relationship(String name, String type, String otherEntity, String inverseName, boolean required, boolean builtIn) {
            this(name, type, otherEntity, inverseName, required, builtIn, false);
        }
    }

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
                    // No diagnostic: the generator failed to run, which says nothing about the JDL.
                    throw new IOException("The generator stopped (exit code " + run.exitCode() + ") without an error message");
                }
                return new Result(false, errors, warnings, List.of(), List.of());
            }
            List<Application> applications = new ArrayList<>();
            Set<String> entities = new TreeSet<>();
            Map<String, EntityModel> models = new TreeMap<>();
            try (Stream<Path> files = Files.walk(root, 2)) {
                for (Path yoRc : files
                    .filter(path -> path.getFileName().toString().equals(".yo-rc.json"))
                    .sorted()
                    .toList()) {
                    Path jhipsterDir = yoRc.getParent().resolve(".jhipster");
                    List<String> appEntities = entityNames(jhipsterDir);
                    entities.addAll(appEntities);
                    for (String name : appEntities) {
                        if (!models.containsKey(name)) {
                            models.put(name, readModel(objectMapper.readTree(jhipsterDir.resolve(name + ".json").toFile()), name));
                        }
                    }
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
            if (!placeholder && entities.isEmpty() && ENTITY_DECLARATION.matcher(withoutComments(jdl)).find()) {
                warnings.add(
                    "No application includes the entities, so none is generated: add `entities *` (or the entity names) to an application block."
                );
            }
            return new Result(true, List.of(), warnings, applications, List.copyOf(entities), resolveNames(models));
        } finally {
            try {
                FileUtils.deleteDirectory(workingDir);
            } catch (IOException e) {
                log.warn("Could not delete the JDL validation folder {}", workingDir, e);
            }
        }
    }

    /** Reads an entity from its {@code .jhipster/<Name>.json}, keeping the relationships of the side that declares them. */
    static EntityModel readModel(JsonNode json, String fallbackName) {
        String name = json.path("name").asString(fallbackName);
        List<Field> fields = new ArrayList<>();
        for (JsonNode field : json.path("fields")) {
            fields.add(
                new Field(
                    field.path("fieldName").asString(""),
                    field.path("fieldType").asString(""),
                    hasRule(field.path("fieldValidateRules"))
                )
            );
        }
        List<Relationship> relationships = new ArrayList<>();
        Set<String> requiredInverses = new HashSet<>();
        for (JsonNode relationship : json.path("relationships")) {
            if ("right".equals(relationship.path("relationshipSide").asString("left"))) {
                if (hasRule(relationship.path("relationshipValidateRules"))) {
                    requiredInverses.add(
                        relationship.path("relationshipName").asString("") +
                            "@" +
                            relationship.path("otherEntityName").asString("").toLowerCase(Locale.ROOT)
                    );
                }
                continue;
            }
            JsonNode inverse = relationship.path("otherEntityRelationshipName");
            relationships.add(
                new Relationship(
                    relationship.path("relationshipName").asString(""),
                    relationship.path("relationshipType").asString(""),
                    relationship.path("otherEntityName").asString(""),
                    inverse.isString() && !inverse.asString().isBlank() ? inverse.asString() : null,
                    hasRule(relationship.path("relationshipValidateRules")),
                    relationship.path("relationshipWithBuiltInEntity").asBoolean(false)
                )
            );
        }
        return new EntityModel(name, fields, relationships, Set.copyOf(requiredInverses));
    }

    private static boolean hasRule(JsonNode rules) {
        if (rules.isString()) {
            return "required".equals(rules.asString());
        }
        for (JsonNode rule : rules) {
            if ("required".equals(rule.asString(""))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The generator writes {@code otherEntityName} with a lower-case first letter: gives each relationship
     * the other entity's declared name, or the name with an upper-case first letter for a built-in entity.
     */
    static List<EntityModel> resolveNames(Map<String, EntityModel> models) {
        Map<String, String> declared = new HashMap<>();
        models.keySet().forEach(name -> declared.put(name.toLowerCase(Locale.ROOT), name));
        List<EntityModel> resolved = new ArrayList<>();
        for (EntityModel model : models.values()) {
            List<Relationship> relationships = model
                .relationships()
                .stream()
                .map(r -> {
                    String other = r.otherEntity();
                    String name = declared.getOrDefault(
                        other.toLowerCase(Locale.ROOT),
                        other.isEmpty() ? other : Character.toUpperCase(other.charAt(0)) + other.substring(1)
                    );
                    EntityModel otherModel = models.get(name);
                    boolean inverseRequired =
                        r.inverseName() != null &&
                        otherModel != null &&
                        otherModel.requiredInverses().contains(r.inverseName() + "@" + model.name().toLowerCase(Locale.ROOT));
                    return new Relationship(r.name(), r.type(), name, r.inverseName(), r.required(), r.builtIn(), inverseRequired);
                })
                .toList();
            resolved.add(new EntityModel(model.name(), List.copyOf(model.fields()), relationships, model.requiredInverses()));
        }
        return List.copyOf(resolved);
    }

    static boolean hasApplicationBlock(String jdl) {
        return APPLICATION_BLOCK.matcher(withoutCommentsAndLiterals(jdl)).find();
    }

    /**
     * The JDL with each comment, string and regular expression ({@code pattern(/.../)}) replaced by a space, in one
     * pass from left to right with the generator's token boundaries (generator-jhipster 9.5.0's reader and lexer):
     * line comments and directive lines ({@code #...}) go first, as the reader removes them; then a regular
     * expression runs from a slash to the last slash on its line, a string from a double quote to the next one, across
     * lines. {@code application {} inside one is not a block. A quote or a slash that nothing closes stays as it is.
     */
    static String withoutCommentsAndLiterals(String source) {
        // The reader drops these before the lexer sees the text, so a slash or a quote in them opens no literal
        String jdl = DIRECTIVE_LINE.matcher(LINE_COMMENT.matcher(source).replaceAll("")).replaceAll("");
        StringBuilder out = new StringBuilder(jdl.length());
        int i = 0;
        int n = jdl.length();
        // Once no closing quote is left, none will be found later; the next line breaks are kept between slashes: no
        // search runs again over the rest of the text
        boolean quotesLeft = true;
        int nextLf = -1;
        int nextCr = -1;
        while (i < n) {
            char c = jdl.charAt(i);
            if (c == '/' && i + 1 < n && jdl.charAt(i + 1) == '*') {
                int end = jdl.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                out.append(' ');
            } else if (c == '/') {
                if (nextLf != n && nextLf <= i) {
                    nextLf = jdl.indexOf('\n', i + 1);
                    nextLf = nextLf < 0 ? n : nextLf;
                }
                if (nextCr != n && nextCr <= i) {
                    nextCr = jdl.indexOf('\r', i + 1);
                    nextCr = nextCr < 0 ? n : nextCr;
                }
                int lineEnd = Math.min(nextLf, nextCr);
                int last = jdl.lastIndexOf('/', lineEnd - 1);
                if (last > i) {
                    i = last + 1;
                    out.append(' ');
                } else {
                    out.append(c);
                    i++;
                }
            } else if (c == '"' && quotesLeft) {
                int close = jdl.indexOf('"', i + 1);
                if (close < 0) {
                    quotesLeft = false;
                    out.append(c);
                    i++;
                } else {
                    i = close + 1;
                    out.append(' ');
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * The JDL with each comment replaced by a space, in one pass: a regular expression would rescan
     * the rest of the text from every unclosed {@code /*}. An unclosed block comment runs to the end.
     */
    static String withoutComments(String jdl) {
        StringBuilder out = new StringBuilder(jdl.length());
        int i = 0;
        int n = jdl.length();
        while (i < n) {
            char c = jdl.charAt(i);
            if (c == '/' && i + 1 < n && jdl.charAt(i + 1) == '*') {
                int end = jdl.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                out.append(' ');
            } else if (c == '/' && i + 1 < n && jdl.charAt(i + 1) == '/') {
                int end = jdl.indexOf('\n', i + 2);
                i = end < 0 ? n : end;
                out.append(' ');
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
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
