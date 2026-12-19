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

package io.github.jhipster.online.mcp;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The skills JHipster Online serves over MCP, loaded once from {@code classpath:/mcp-skills/}. Every
 * file of a skill becomes a resource {@code skill://<skill-path>/<file-path>}, with its SHA-256
 * digest and size, as the MCP Skills extension ({@code io.modelcontextprotocol/skills}) requires.
 */
@Component
public class SkillCatalog {

    private static final Logger log = LoggerFactory.getLogger(SkillCatalog.class);

    public static final String SCHEME = "skill://";

    public static final String DIRECTORY_MIME_TYPE = "inode/directory";

    static final String CLASSPATH_ROOT = "mcp-skills/";

    /** Limits of the Skills extension, per skill. */
    static final int MAX_FILES_PER_SKILL = 512;

    static final long MAX_BYTES_PER_SKILL = 16L * 1024 * 1024;

    private static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");

    private static final Pattern FRONTMATTER = Pattern.compile("\\A---\\r?\\n(.*?)\\r?\\n---\\r?\\n", Pattern.DOTALL);

    /** A file of a skill. {@code text} is null for a file that is not UTF-8. */
    public record SkillFile(String uri, String name, String mimeType, byte[] bytes, String text, String digest) {
        public long size() {
            return bytes.length;
        }
    }

    /** A skill: its path ({@code jhipster/jdl}), frontmatter and files, {@code SKILL.md} first. */
    public record Skill(String path, String name, String description, Map<String, Object> frontmatter, List<SkillFile> files) {
        public String uri() {
            return SCHEME + path + "/SKILL.md";
        }

        public SkillFile skillMd() {
            return files.get(0);
        }
    }

    private final List<Skill> skills;

    private final Map<String, SkillFile> filesByUri;

    /** Directory URI (no trailing slash) to the URIs of its direct children; a child ending in "/" is a directory. */
    private final Map<String, TreeSet<String>> directories;

    public SkillCatalog() throws IOException {
        this(CLASSPATH_ROOT);
    }

    SkillCatalog(String classpathRoot) throws IOException {
        Map<String, byte[]> files = readClasspath(classpathRoot);
        List<Skill> loaded = new ArrayList<>();
        for (String skillMdPath : files.keySet()) {
            if (skillMdPath.equals("SKILL.md") || skillMdPath.endsWith("/SKILL.md")) {
                String skillPath = skillMdPath.equals("SKILL.md")
                    ? ""
                    : skillMdPath.substring(0, skillMdPath.length() - "/SKILL.md".length());
                if (skillPath.isEmpty()) {
                    throw new IllegalStateException("A SKILL.md must sit in a skill folder, not at the root of " + classpathRoot);
                }
                loaded.add(buildSkill(skillPath, files));
            }
        }
        this.skills = List.copyOf(loaded);
        Map<String, SkillFile> byUri = new LinkedHashMap<>();
        Map<String, TreeSet<String>> dirs = new TreeMap<>();
        for (Skill skill : skills) {
            for (SkillFile file : skill.files()) {
                byUri.putIfAbsent(file.uri(), file);
            }
        }
        for (String uri : byUri.keySet()) {
            String child = uri;
            int slash;
            while ((slash = child.lastIndexOf('/')) > SCHEME.length() - 1) {
                String parent = child.substring(0, slash);
                boolean isDirectory = !child.equals(uri);
                dirs.computeIfAbsent(parent, key -> new TreeSet<>()).add(isDirectory ? child + "/" : child);
                child = parent;
            }
        }
        this.filesByUri = Collections.unmodifiableMap(byUri);
        this.directories = Collections.unmodifiableMap(dirs);
        log.info("Serving {} MCP skill(s): {}", skills.size(), skills.stream().map(Skill::uri).toList());
    }

    public List<Skill> skills() {
        return skills;
    }

    public Optional<Skill> skill(String skillMdUri) {
        return skills
            .stream()
            .filter(skill -> skill.uri().equals(skillMdUri))
            .findFirst();
    }

    public Optional<Skill> skillNamed(String name) {
        return skills
            .stream()
            .filter(skill -> skill.name().equals(name))
            .findFirst();
    }

    public Optional<SkillFile> file(String uri) {
        return Optional.ofNullable(uri == null ? null : filesByUri.get(uri));
    }

    public List<SkillFile> files() {
        return List.copyOf(filesByUri.values());
    }

    /** A directory entry: a file, or a subdirectory with {@link #DIRECTORY_MIME_TYPE}. */
    public record DirectoryEntry(String uri, String name, String mimeType) {}

    /** The direct children of a directory, or empty when the URI is not a directory. */
    public Optional<List<DirectoryEntry>> directory(String uri) {
        if (uri == null) {
            return Optional.empty();
        }
        TreeSet<String> children = directories.get(uri);
        if (children == null) {
            return Optional.empty();
        }
        List<DirectoryEntry> entries = new ArrayList<>();
        for (String child : children) {
            if (child.endsWith("/")) {
                String directoryUri = child.substring(0, child.length() - 1);
                entries.add(new DirectoryEntry(directoryUri, lastSegment(directoryUri), DIRECTORY_MIME_TYPE));
            } else {
                SkillFile file = filesByUri.get(child);
                entries.add(new DirectoryEntry(file.uri(), file.name(), file.mimeType()));
            }
        }
        return Optional.of(entries);
    }

    private static Skill buildSkill(String skillPath, Map<String, byte[]> files) {
        for (String segment : skillPath.split("/")) {
            if (!SEGMENT.matcher(segment).matches()) {
                throw new IllegalStateException("Invalid skill path: " + skillPath);
            }
        }
        byte[] skillMdBytes = files.get(skillPath + "/SKILL.md");
        String skillMd = decode(skillMdBytes);
        if (skillMd == null) {
            throw new IllegalStateException(skillPath + "/SKILL.md is not UTF-8");
        }
        Map<String, Object> frontmatter = parseFrontmatter(skillPath, skillMd);
        String name = String.valueOf(frontmatter.get("name"));
        if (!skillPath.equals(name) && !skillPath.endsWith("/" + name)) {
            throw new IllegalStateException("The last segment of " + skillPath + " must equal the skill name '" + name + "'");
        }
        if (!(frontmatter.get("description") instanceof String description) || description.isBlank()) {
            throw new IllegalStateException(skillPath + "/SKILL.md has no description");
        }
        List<SkillFile> skillFiles = new ArrayList<>();
        skillFiles.add(file(skillPath, "SKILL.md", skillMdBytes));
        String prefix = skillPath + "/";
        long total = skillMdBytes.length;
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String path = entry.getKey();
            if (path.startsWith(prefix) && !path.equals(prefix + "SKILL.md")) {
                skillFiles.add(file(skillPath, path.substring(prefix.length()), entry.getValue()));
                total += entry.getValue().length;
            }
        }
        if (skillFiles.size() > MAX_FILES_PER_SKILL || total > MAX_BYTES_PER_SKILL) {
            throw new IllegalStateException("Skill " + skillPath + " exceeds the Skills extension limits (512 files, 16 MiB)");
        }
        return new Skill(skillPath, name, (String) frontmatter.get("description"), frontmatter, List.copyOf(skillFiles));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseFrontmatter(String skillPath, String skillMd) {
        var matcher = FRONTMATTER.matcher(skillMd);
        if (!matcher.find()) {
            throw new IllegalStateException(skillPath + "/SKILL.md does not start with YAML frontmatter");
        }
        Object parsed = new Yaml(new SafeConstructor(new LoaderOptions())).load(matcher.group(1));
        if (!(parsed instanceof Map<?, ?> map) || !(map.get("name") instanceof String)) {
            throw new IllegalStateException(skillPath + "/SKILL.md frontmatter has no name");
        }
        if (map.containsKey("allowed-tools")) {
            throw new IllegalStateException(skillPath + "/SKILL.md must not set allowed-tools: remote clients have no local tools");
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>((Map<String, Object>) map));
    }

    private static SkillFile file(String skillPath, String relativePath, byte[] bytes) {
        for (String segment : relativePath.split("/")) {
            if (!SEGMENT.matcher(segment).matches()) {
                throw new IllegalStateException("Invalid file path in skill " + skillPath + ": " + relativePath);
            }
        }
        String text = decode(bytes);
        String uri = SCHEME + skillPath + "/" + relativePath;
        return new SkillFile(uri, lastSegment(uri), mimeType(relativePath, text != null), bytes, text, digest(bytes));
    }

    static String mimeType(String path, boolean text) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".md")) {
            return "text/markdown";
        }
        if (lower.endsWith(".json")) {
            return "application/json";
        }
        if (lower.endsWith(".yml") || lower.endsWith(".yaml")) {
            return "application/yaml";
        }
        return text ? "text/plain" : "application/octet-stream";
    }

    static String digest(byte[] bytes) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static String lastSegment(String uri) {
        return uri.substring(uri.lastIndexOf('/') + 1);
    }

    /** Reads every file under the classpath folder, keyed by its path relative to that folder. */
    private static Map<String, byte[]> readClasspath(String classpathRoot) throws IOException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Map<String, byte[]> files = new TreeMap<>();
        Resource[] roots = resolver.getResources("classpath:" + classpathRoot);
        if (roots.length == 0 || !roots[0].exists()) {
            log.warn("No MCP skills found in classpath:{}", classpathRoot);
            return files;
        }
        String rootUrl = roots[0].getURL().toString();
        for (Resource resource : resolver.getResources("classpath:" + classpathRoot + "**/*")) {
            if (!resource.isReadable()) {
                continue;
            }
            String url = resource.getURL().toString();
            if (!url.startsWith(rootUrl) || url.endsWith("/")) {
                continue;
            }
            String relative = url.substring(rootUrl.length());
            if (relative.startsWith("/")) {
                relative = relative.substring(1);
            }
            try (InputStream input = resource.getInputStream()) {
                files.put(relative, input.readAllBytes());
            }
        }
        return files;
    }
}
