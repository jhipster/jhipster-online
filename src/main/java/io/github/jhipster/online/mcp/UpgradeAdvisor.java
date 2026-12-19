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

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Names the steps to upgrade a JHipster application to the generator version Online runs. Every rule comes from that
 * generator's own {@code upgrade} sub-generator (its checks and README) or from the "Upgrading an application" page
 * of jhipster.tech; nothing is run.
 */
final class UpgradeAdvisor {

    static final String DOCS_URL = "https://www.jhipster.tech/upgrading-an-application/";

    static final String MIGRATE_URL = "https://github.com/jhipster/generator-jhipster-migrate/";

    /** The Node.js and npm versions the target generator's package.json requires ({@code engines}). */
    static final String NODE_ENGINES = "Node.js ^22.18.0 or >=24.11.0, and npm 10 or later";

    /**
     * The generator version whose {@code engines} {@link #NODE_ENGINES} was read from. A test checks that it is the version
     * of the Docker image, so an image bump fails the build until {@link #NODE_ENGINES} is checked again.
     */
    static final String NODE_ENGINES_CHECKED_FOR = "9.5.0";

    /** A plain version, as `jhipster upgrade` needs it: not a range (^9.4.0, ~8.11.0) nor a tag (latest). */
    private static final Pattern VERSION = Pattern.compile("v?(\\d+)\\.(\\d+)\\.(\\d+)");

    private UpgradeAdvisor() {}

    record Version(int major, int minor, int patch) implements Comparable<Version> {
        static Version parse(String text) {
            if (text == null) {
                return null;
            }
            Matcher matcher = VERSION.matcher(text.strip());
            if (!matcher.matches()) {
                return null;
            }
            try {
                return new Version(
                    Integer.parseInt(matcher.group(1)),
                    Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3))
                );
            } catch (NumberFormatException e) {
                return null;
            }
        }

        @Override
        public int compareTo(Version other) {
            int major = Integer.compare(this.major, other.major);
            if (major != 0) {
                return major;
            }
            int minor = Integer.compare(this.minor, other.minor);
            return minor != 0 ? minor : Integer.compare(this.patch, other.patch);
        }

        @Override
        public String toString() {
            return major + "." + minor + "." + patch;
        }
    }

    record Advice(
        String currentVersion,
        String versionSource,
        String targetVersion,
        String status,
        List<String> blueprints,
        List<String> steps,
        List<String> warnings,
        List<String> links
    ) {}

    static Advice advise(ObjectMapper objectMapper, String yoRc, String packageJson, String target) {
        JsonNode config = parseObject(objectMapper, yoRc, "yoRc").path("generator-jhipster");
        if (!config.isObject()) {
            throw new IllegalArgumentException("yoRc must be a JSON object with a \"generator-jhipster\" object.");
        }
        List<String> warnings = new ArrayList<>();
        List<String> blueprints = new ArrayList<>();
        for (JsonNode blueprint : config.path("blueprints")) {
            String name = blueprint.isObject() ? blueprint.path("name").asString("") : blueprint.asString("");
            if (!name.isBlank()) {
                blueprints.add(name);
            }
        }

        // The upgrade sub-generator reads the version from package.json; .yo-rc.json is the fallback.
        Version current = null;
        String source = null;
        boolean inDependenciesOnly = false;
        boolean dependencyMissing = false;
        String declaredNotPlain = null;
        if (packageJson != null && !packageJson.isBlank()) {
            JsonNode pkg = parseObject(objectMapper, packageJson, "packageJson");
            String declared = pkg.path("devDependencies").path("generator-jhipster").asString(null);
            if (declared == null) {
                declared = pkg.path("dependencies").path("generator-jhipster").asString(null);
                inDependenciesOnly = declared != null;
            }
            if (declared == null) {
                dependencyMissing = true;
                warnings.add(
                    "package.json declares no generator-jhipster dependency: `jhipster upgrade` stops with \"No generator-jhipster dependency found in your package.json\"."
                );
            } else {
                current = Version.parse(declared);
                if (current == null) {
                    // jhipster upgrade compares this raw string for its JHipster 7 checks: "^7.9.4" is not seen as 7.9.4
                    declaredNotPlain = declared;
                    warnings.add(
                        "package.json's generator-jhipster version \"" +
                            declared +
                            "\" is a range or a tag, not a plain version: the version below comes from .yo-rc.json. `jhipster upgrade` reads the raw value for its JHipster 7 checks, so set it to the exact version the project was generated with before upgrading."
                    );
                } else if (!declared.equals(current.toString())) {
                    // "v7.9.4" or " 7.9.4": the version is read, but jhipster upgrade's raw comparison with "7.9.4" fails
                    declaredNotPlain = declared;
                    source = "package.json";
                    warnings.add(
                        "package.json's generator-jhipster version \"" +
                            declared +
                            "\" is not written as a plain version: `jhipster upgrade` compares the raw value for its JHipster 7 checks, so write it as \"" +
                            current +
                            "\" before upgrading."
                    );
                } else {
                    source = "package.json";
                }
            }
            if (inDependenciesOnly) {
                warnings.add(
                    "generator-jhipster is in package.json's dependencies: `jhipster upgrade` reads only devDependencies and stops with \"No generator-jhipster dependency found in your package.json\"."
                );
            }
        }
        if (current == null) {
            current = Version.parse(config.path("jhipsterVersion").asString(null));
            source = current == null ? null : ".yo-rc.json";
        }

        Version targetVersion = Version.parse(target);
        List<String> steps = new ArrayList<>();
        List<String> links = new ArrayList<>(List.of(DOCS_URL, "https://github.com/jhipster/generator-jhipster/releases/tag/v" + target));
        String status;

        if (current == null) {
            status = "unknown";
            warnings.add("No JHipster version found: give the project's package.json, or a .yo-rc.json with jhipsterVersion.");
        } else if (current.compareTo(targetVersion) > 0) {
            status = "newer";
            warnings.add("The application uses JHipster " + current + ", newer than the " + target + " JHipster Online runs.");
        } else if (current.compareTo(targetVersion) == 0) {
            status = "up-to-date";
        } else if (current.major() < 8) {
            status = "migrate";
            links.add(MIGRATE_URL);
            steps.add(
                "JHipster " +
                    current +
                    " is a JHipster 7 or earlier application: jhipster.tech recommends the migrate blueprint for it. Install it with `npm install -g generator-jhipster-migrate`, run `jhipster-migrate` in the project, resolve the conflicts, commit."
            );
            if (!"7.9.4".equals(current.toString())) {
                steps.add(
                    "`jhipster upgrade` itself refuses a project before JHipster 8 that is not on 7.9.4 (\"Upgrade the project to JHipster 7.9.4 before upgrading to the latest version.\"): to use it instead of the migrate blueprint, bring the project to 7.9.4 first."
                );
            } else if (blueprints.isEmpty() && declaredNotPlain == null && (packageJson == null || packageJson.isBlank())) {
                // Only .yo-rc.json was read: the exact devDependencies entry the command checks is not known
                steps.add(
                    "On 7.9.4 without blueprints, `npx generator-jhipster@" +
                        target +
                        " upgrade` also accepts the project, if you prefer it to the migrate blueprint, provided package.json's devDependencies declares generator-jhipster as exactly \"7.9.4\": check it first, and set it to \"7.9.4\" if it is missing or written differently."
                );
            } else if (blueprints.isEmpty() && declaredNotPlain == null) {
                steps.add(
                    "On 7.9.4 without blueprints, `npx generator-jhipster@" +
                        target +
                        " upgrade` also accepts the project, if you prefer it to the migrate blueprint."
                );
            }
            if (!blueprints.isEmpty()) {
                warnings.add(
                    "`jhipster upgrade` does not support a project before JHipster 8 with blueprints (" +
                        String.join(", ", blueprints) +
                        "): use the migrate blueprint."
                );
            }
        } else {
            status = "upgrade";
        }

        if ("upgrade".equals(status) || "migrate".equals(status)) {
            List<String> prerequisites = List.of(
                "Install " + NODE_ENGINES + " (what generator-jhipster " + target + " requires), and git.",
                "Commit or stash every local change: the upgrade stops on uncommitted changes. Run it from your development branch, not from the jhipster_upgrade branch."
            );
            steps.addAll(0, prerequisites);
            if (declaredNotPlain != null && current != null) {
                steps.add(
                    0,
                    "Set generator-jhipster in package.json's devDependencies to \"" +
                        current +
                        "\" instead of \"" +
                        declaredNotPlain +
                        "\", the exact version the project was generated with, and commit."
                );
            }
            if (dependencyMissing && current != null) {
                // The version comes from .yo-rc.json: put it back where `jhipster upgrade` reads it
                steps.add(
                    0,
                    "Add generator-jhipster to package.json's devDependencies at \"" +
                        current +
                        "\", the version the project was generated with (from .yo-rc.json), run `npm install`, and commit: without it `jhipster upgrade` stops."
                );
            }
            if (inDependenciesOnly) {
                steps.add(
                    0,
                    "Move generator-jhipster from dependencies to devDependencies in package.json, at the version the project was generated with, and commit."
                );
            }
        }
        if ("upgrade".equals(status)) {
            if (current.major() < targetVersion.major() || targetVersion.minor() - current.minor() > 3) {
                steps.add(
                    "The application is " +
                        (current.major() < targetVersion.major() ? "at least one major version" : "several minor versions") +
                        " behind: jhipster.tech suggests upgrading gradually, testing between versions, and reading each release's notes."
                );
            }
            steps.add(
                "In the project root, run `npx generator-jhipster@" +
                    target +
                    " upgrade`. It regenerates the application with the project's current version on a jhipster_upgrade branch, merges that reference, regenerates with " +
                    target +
                    ", and merges the result into your branch."
            );
            steps.add("Resolve the merge conflicts, if any. Do not commit anything on the jhipster_upgrade branch.");
            steps.add("The upgrade removes node_modules and package-lock.json: run `npm install`, then build and run the tests.");
            steps.add(
                "To change the configuration (for example the database), run a separate `npx generator-jhipster@" +
                    target +
                    " upgrade --apply-config` with the app options, such as `--db postgresql`, after this upgrade is merged."
            );
            if (!blueprints.isEmpty()) {
                warnings.add(
                    "The application uses blueprints (" +
                        String.join(", ", blueprints) +
                        "): check that each has a release for JHipster " +
                        target +
                        " before upgrading."
                );
            }
        }
        return new Advice(current == null ? null : current.toString(), source, target, status, blueprints, steps, warnings, links);
    }

    private static JsonNode parseObject(ObjectMapper objectMapper, String text, String name) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("The argument '" + name + "' is required.");
        }
        try {
            JsonNode node = objectMapper.readTree(text);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException(name + " must be a JSON object.");
            }
            return node;
        } catch (JacksonException e) {
            throw new IllegalArgumentException(name + " is not valid JSON.");
        }
    }
}
