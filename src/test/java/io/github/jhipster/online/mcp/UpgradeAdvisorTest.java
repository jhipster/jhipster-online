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

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class UpgradeAdvisorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static String yoRc(String version, String blueprints) {
        return (
            "{\"generator-jhipster\": {\"baseName\": \"shop\"" +
            (version == null ? "" : ", \"jhipsterVersion\": \"" + version + "\"") +
            (blueprints == null ? "" : ", \"blueprints\": " + blueprints) +
            "}}"
        );
    }

    @Test
    void anEightAppIsUpgradedWithTheTargetGenerator() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(JSON, yoRc("8.11.0", null), null, "9.5.0");
        assertThat(advice.status()).isEqualTo("upgrade");
        assertThat(advice.currentVersion()).isEqualTo("8.11.0");
        assertThat(advice.versionSource()).isEqualTo(".yo-rc.json");
        assertThat(advice.steps()).anyMatch(step -> step.contains("npx generator-jhipster@9.5.0 upgrade"));
        assertThat(advice.steps()).anyMatch(step -> step.contains("at least one major version"));
        assertThat(advice.steps().get(0)).contains("Node.js");
    }

    @Test
    void packageJsonWinsOverYoRc() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(
            JSON,
            yoRc("8.0.0", null),
            "{\"devDependencies\": {\"generator-jhipster\": \"9.4.0\"}}",
            "9.5.0"
        );
        assertThat(advice.currentVersion()).isEqualTo("9.4.0");
        assertThat(advice.versionSource()).isEqualTo("package.json");
        assertThat(advice.steps()).noneMatch(step -> step.contains("behind"));
    }

    @Test
    void aSevenAppNeedsTheMigrateBlueprint() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(JSON, yoRc("7.9.3", "[{\"name\": \"generator-jhipster-x\"}]"), null, "9.5.0");
        assertThat(advice.status()).isEqualTo("migrate");
        assertThat(advice.steps()).anyMatch(step -> step.contains("jhipster-migrate"));
        assertThat(advice.steps()).anyMatch(step -> step.contains("7.9.4"));
        assertThat(advice.warnings()).anyMatch(warning -> warning.contains("generator-jhipster-x"));
        assertThat(advice.links()).contains(UpgradeAdvisor.MIGRATE_URL);
    }

    @Test
    void upToDateNewerAndUnknown() {
        assertThat(UpgradeAdvisor.advise(JSON, yoRc("9.5.0", null), null, "9.5.0").status()).isEqualTo("up-to-date");
        assertThat(UpgradeAdvisor.advise(JSON, yoRc("10.0.0", null), null, "9.5.0").status()).isEqualTo("newer");
        UpgradeAdvisor.Advice unknown = UpgradeAdvisor.advise(JSON, yoRc(null, null), "{\"name\": \"x\"}", "9.5.0");
        assertThat(unknown.status()).isEqualTo("unknown");
        assertThat(unknown.warnings()).anyMatch(warning -> warning.contains("No generator-jhipster dependency"));
        assertThat(unknown.steps()).isEmpty();
    }

    @Test
    void rejectsWhatIsNotAYoRc() {
        assertThatThrownBy(() -> UpgradeAdvisor.advise(JSON, "{", null, "9.5.0")).hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> UpgradeAdvisor.advise(JSON, "{}", null, "9.5.0")).hasMessageContaining("generator-jhipster");
        assertThatThrownBy(() -> UpgradeAdvisor.advise(JSON, yoRc("8.0.0", null), "[]", "9.5.0")).hasMessageContaining("packageJson");
    }

    @Test
    void generatorInDependenciesMustMoveToDevDependencies() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(
            JSON,
            yoRc("8.7.3", null),
            "{\"dependencies\": {\"generator-jhipster\": \"8.7.3\"}}",
            "9.5.0"
        );
        assertThat(advice.status()).isEqualTo("upgrade");
        assertThat(advice.warnings()).anyMatch(w -> w.contains("reads only devDependencies"));
        assertThat(advice.steps().get(0)).contains("Move generator-jhipster from dependencies to devDependencies");
    }

    @Test
    void aPackageJsonWithoutTheGeneratorGetsAStepToRestoreIt() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(JSON, yoRc("8.11.0", null), "{}", "9.5.0");
        assertThat(advice.status()).isEqualTo("upgrade");
        assertThat(advice.currentVersion()).isEqualTo("8.11.0");
        assertThat(advice.versionSource()).isEqualTo(".yo-rc.json");
        assertThat(advice.warnings()).anyMatch(w -> w.contains("No generator-jhipster dependency"));
        int restore = indexOf(advice, "Add generator-jhipster to package.json's devDependencies at \"8.11.0\"");
        int upgrade = indexOf(advice, "npx generator-jhipster@9.5.0 upgrade");
        assertThat(restore).isNotNegative().isLessThan(upgrade);
    }

    @Test
    void withoutAPackageJsonNoRestoreStepIsAdded() {
        // Nothing says the dependency is missing: the project's package.json was simply not given
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(JSON, yoRc("8.11.0", null), null, "9.5.0");
        assertThat(advice.status()).isEqualTo("upgrade");
        assertThat(advice.warnings()).noneMatch(w -> w.contains("No generator-jhipster dependency"));
        assertThat(advice.steps()).noneMatch(step -> step.contains("Add generator-jhipster to package.json"));
    }

    private static int indexOf(UpgradeAdvisor.Advice advice, String text) {
        for (int i = 0; i < advice.steps().size(); i++) {
            if (advice.steps().get(i).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void appsBeforeEightAreTreatedLikeSeven() {
        UpgradeAdvisor.Advice six = UpgradeAdvisor.advise(JSON, yoRc("6.10.5", "[\"generator-jhipster-x\"]"), null, "9.5.0");
        assertThat(six.status()).isEqualTo("migrate");
        assertThat(six.steps()).anyMatch(step -> step.contains("7.9.4 first"));
        assertThat(six.warnings()).anyMatch(w -> w.contains("before JHipster 8 with blueprints"));
        assertThat(six.steps()).anyMatch(step -> step.contains("npm install -g generator-jhipster-migrate"));
    }

    @Test
    void sevenNineFourWithoutBlueprintsMayAlsoUseUpgrade() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(
            JSON,
            yoRc("7.9.4", null),
            "{\"devDependencies\": {\"generator-jhipster\": \"7.9.4\"}}",
            "9.5.0"
        );
        assertThat(advice.status()).isEqualTo("migrate");
        assertThat(advice.steps()).anyMatch(
            step -> step.contains("`npx generator-jhipster@9.5.0 upgrade` also accepts the project") && !step.contains("check it first")
        );
        assertThat(advice.steps()).noneMatch(step -> step.contains("7.9.4 first"));
    }

    @Test
    void sevenNineFourWithoutPackageJsonAsksToCheckTheDeclarationFirst() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(JSON, yoRc("7.9.4", null), null, "9.5.0");
        assertThat(advice.steps()).anyMatch(
            step -> step.contains("also accepts the project") && step.contains("exactly \"7.9.4\": check it first")
        );
    }

    @Test
    void unreadableVersionsAreUnknownWithAWarning() {
        assertThat(UpgradeAdvisor.advise(JSON, yoRc("99999999999.0.0", null), null, "9.5.0").status()).isEqualTo("unknown");
        UpgradeAdvisor.Advice latest = UpgradeAdvisor.advise(
            JSON,
            yoRc(null, null),
            "{\"devDependencies\": {\"generator-jhipster\": \"latest\"}}",
            "9.5.0"
        );
        assertThat(latest.status()).isEqualTo("unknown");
        assertThat(latest.warnings()).anyMatch(w -> w.contains("is a range or a tag"));
    }

    @Test
    void aRangeInPackageJsonIsNotAVersion() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(
            JSON,
            yoRc("8.11.0", null),
            "{\"devDependencies\": {\"generator-jhipster\": \"~8.11.0\"}}",
            "9.5.0"
        );
        assertThat(advice.status()).isEqualTo("upgrade");
        assertThat(advice.currentVersion()).isEqualTo("8.11.0");
        assertThat(advice.versionSource()).isEqualTo(".yo-rc.json");
        assertThat(advice.warnings()).anyMatch(warning -> warning.contains("\"~8.11.0\" is a range or a tag"));
        assertThat(advice.steps().get(0)).contains("\"8.11.0\" instead of \"~8.11.0\"");
    }

    @Test
    void aSevenNineFourRangeDoesNotPassTheSevenNineFourCheck() {
        // jhipster upgrade compares the raw "^7.9.4": it is not 7.9.4 for it, so the shortcut must not be offered
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(
            JSON,
            yoRc("7.9.4", null),
            "{\"devDependencies\": {\"generator-jhipster\": \"^7.9.4\"}}",
            "9.5.0"
        );
        assertThat(advice.status()).isEqualTo("migrate");
        assertThat(advice.currentVersion()).isEqualTo("7.9.4");
        assertThat(advice.versionSource()).isEqualTo(".yo-rc.json");
        assertThat(advice.steps()).noneMatch(step -> step.contains("also accepts the project"));
        assertThat(advice.steps()).anyMatch(step -> step.contains("\"7.9.4\" instead of \"^7.9.4\""));
    }

    @Test
    void anExactSevenNineFourInPackageJsonMayAlsoUseUpgrade() {
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(
            JSON,
            yoRc("7.9.4", null),
            "{\"devDependencies\": {\"generator-jhipster\": \"7.9.4\"}}",
            "9.5.0"
        );
        assertThat(advice.versionSource()).isEqualTo("package.json");
        assertThat(advice.steps()).anyMatch(step -> step.contains("also accepts the project"));
    }

    @Test
    void aLeadingVInPackageJsonDoesNotPassTheSevenNineFourCheck() {
        // jhipster upgrade compares the raw "v7.9.4" with "7.9.4"
        UpgradeAdvisor.Advice advice = UpgradeAdvisor.advise(
            JSON,
            yoRc("7.9.4", null),
            "{\"devDependencies\": {\"generator-jhipster\": \"v7.9.4\"}}",
            "9.5.0"
        );
        assertThat(advice.currentVersion()).isEqualTo("7.9.4");
        assertThat(advice.steps()).noneMatch(step -> step.contains("also accepts the project"));
        assertThat(advice.steps()).anyMatch(step -> step.contains("\"7.9.4\" instead of \"v7.9.4\""));
    }

    @Test
    void aLeadingVIsAPlainVersion() {
        assertThat(UpgradeAdvisor.advise(JSON, yoRc("v9.4.0", null), null, "9.5.0").currentVersion()).isEqualTo("9.4.0");
    }
}
