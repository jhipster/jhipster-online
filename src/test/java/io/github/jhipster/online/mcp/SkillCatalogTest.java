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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class SkillCatalogTest {

    @Test
    void servesTheFourRemoteSkills() throws Exception {
        SkillCatalog catalog = new SkillCatalog();
        assertThat(catalog.skills())
            .extracting(SkillCatalog.Skill::uri)
            .containsExactlyInAnyOrder(
                "skill://jhipster/jdl/SKILL.md",
                "skill://jhipster/online-new-app/SKILL.md",
                "skill://jhipster/online-entities/SKILL.md",
                "skill://jhipster/online-ci-cd/SKILL.md"
            );
        for (SkillCatalog.Skill skill : catalog.skills()) {
            assertThat(skill.skillMd().uri()).isEqualTo(skill.uri());
            assertThat(skill.skillMd().mimeType()).isEqualTo("text/markdown");
            assertThat(skill.frontmatter()).containsKeys("name", "description", "metadata").doesNotContainKey("allowed-tools");
            // A remote skill must not tell the agent to run the local helper or the CLI itself.
            assertThat(skill.skillMd().text()).doesNotContain("jh.mjs").doesNotContain("CLAUDE_PLUGIN_ROOT");
            for (SkillCatalog.SkillFile file : skill.files()) {
                String expected = "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.bytes()));
                assertThat(file.digest()).isEqualTo(expected);
                assertThat(file.text().getBytes(StandardCharsets.UTF_8)).hasSize((int) file.size());
            }
        }
    }

    @Test
    void relativeLinksOfSkillsPointToServedFiles() throws Exception {
        SkillCatalog catalog = new SkillCatalog();
        var link = java.util.regex.Pattern.compile("\\]\\((?!https?:)([^)#]+)\\)");
        for (SkillCatalog.Skill skill : catalog.skills()) {
            var matcher = link.matcher(skill.skillMd().text());
            while (matcher.find()) {
                String uri = SkillCatalog.SCHEME + skill.path() + "/" + matcher.group(1);
                assertThat(catalog.file(uri))
                    .as(skill.name() + " links " + matcher.group(1))
                    .isPresent();
            }
        }
    }

    @Test
    void directories() throws Exception {
        SkillCatalog catalog = new SkillCatalog();
        assertThat(catalog.directory("skill://jhipster")).get().asList().hasSize(4);
        assertThat(catalog.directory("skill://jhipster/")).isEmpty();
        assertThat(catalog.directory("skill://jhipster/jdl/SKILL.md")).isEmpty();
        assertThat(catalog.directory("skill:/")).isEmpty();
        assertThat(catalog.directory("skill://")).isEmpty();
    }

    @Test
    void refusesASkillWhosePathDoesNotEndWithItsName() {
        assertThatThrownBy(() -> new SkillCatalog("mcp-skills-test/bad-name/")).hasMessageContaining("must equal the skill name");
    }

    @Test
    void refusesAllowedTools() {
        assertThatThrownBy(() -> new SkillCatalog("mcp-skills-test/allowed-tools/")).hasMessageContaining("allowed-tools");
    }
}
