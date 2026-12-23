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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The generator version is written in several places: the Docker image Online runs, {@link McpReadTools#generatorVersion()},
 * the skills' metadata and the Node.js requirement of {@link UpgradeAdvisor}. They must agree, or upgrade_advisor and the
 * skills describe another generator than the one Online runs.
 */
class GeneratorVersionConsistencyTest {

    private static final Pattern IMAGE = Pattern.compile("^FROM jhipster/jhipster:v(\\S+)", Pattern.MULTILINE);

    private static final Pattern SKILL_GENERATOR = Pattern.compile("^\\s+generator: '([^']+)'", Pattern.MULTILINE);

    @Test
    void everyCopyOfTheGeneratorVersionMatchesTheDockerImage() throws IOException {
        Matcher image = IMAGE.matcher(Files.readString(Path.of("Dockerfile"), StandardCharsets.UTF_8));
        assertThat(image.find()).as("FROM jhipster/jhipster:v<version> in the Dockerfile").isTrue();
        String version = image.group(1);

        assertThat(McpReadTools.generatorVersion()).isEqualTo(version);
        assertThat(UpgradeAdvisor.NODE_ENGINES_CHECKED_FOR)
            .as("NODE_ENGINES was read from another generator version: check its engines again")
            .isEqualTo(version);

        List<Path> skills;
        try (Stream<Path> files = Files.walk(Path.of("src/main/resources/mcp-skills"))) {
            skills = files.filter(file -> file.getFileName().toString().equals("SKILL.md")).toList();
        }
        assertThat(skills).isNotEmpty();
        for (Path skill : skills) {
            Matcher generator = SKILL_GENERATOR.matcher(Files.readString(skill, StandardCharsets.UTF_8));
            assertThat(generator.find())
                .as(skill + " states metadata.generator")
                .isTrue();
            assertThat(generator.group(1)).as(skill.toString()).isEqualTo(version);
        }
    }
}
