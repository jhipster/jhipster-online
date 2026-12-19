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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.TransportException;
import org.eclipse.jgit.lib.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Pushes to local bare repositories: a ref the remote refuses fails the push instead of passing silently. */
class GitServiceTest {

    private static final String ORGANIZATION = "jhipster";

    @TempDir
    Path root;

    private GitService gitService;

    private User user;

    @BeforeEach
    void setUp() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getGithub().setHost(root.toUri().toString().replaceAll("/$", ""));
        gitService = new GitService(properties, mock(GenerationTaskService.class));
        user = new User();
        user.setLogin("jane");
        user.setGithubUser("jane");
        user.setGithubOAuthToken("token");
    }

    @Test
    void aNewApplicationIsPushed() throws Exception {
        File bare = bare("shop");

        gitService.pushNewApplicationToGit(user, application("app"), ORGANIZATION, "shop", GitProvider.GITHUB);

        assertThat(head(bare, "refs/heads/main")).isNotNull();
    }

    @Test
    void aRejectedInitialPushFails() throws Exception {
        // The remote already has an unrelated main: the push is not a fast-forward and the remote refuses it
        File bare = bare("shop");
        gitService.pushNewApplicationToGit(user, application("first"), ORGANIZATION, "shop", GitProvider.GITHUB);
        ObjectId before = head(bare, "refs/heads/main");

        assertThatThrownBy(() -> gitService.pushNewApplicationToGit(user, application("second"), ORGANIZATION, "shop", GitProvider.GITHUB))
            .isInstanceOf(TransportException.class)
            .hasMessageContaining("refs/heads/main")
            .hasMessageContaining("REJECTED_NONFASTFORWARD");
        assertThat(head(bare, "refs/heads/main")).isEqualTo(before);
    }

    @Test
    void aBranchIsPushed() throws Exception {
        File bare = bare("shop");
        gitService.pushNewApplicationToGit(user, application("app"), ORGANIZATION, "shop", GitProvider.GITHUB);

        try (Git clone = gitService.cloneShallow(user, root.resolve("clone").toFile(), ORGANIZATION, "shop", GitProvider.GITHUB)) {
            gitService.createBranch(clone, "jhipster-online/feature");
            commitFile(clone, "feature.txt");

            gitService.pushBranch(clone, user, GitProvider.GITHUB, "jhipster-online/feature");
        }

        assertThat(head(bare, "refs/heads/jhipster-online/feature")).isNotNull();
    }

    @Test
    void aRejectedBranchFails() throws Exception {
        // The branch already exists on the remote with other commits: the push is refused, so no pull request follows
        File bare = bare("shop");
        gitService.pushNewApplicationToGit(user, application("app"), ORGANIZATION, "shop", GitProvider.GITHUB);
        try (Git first = gitService.cloneShallow(user, root.resolve("first").toFile(), ORGANIZATION, "shop", GitProvider.GITHUB)) {
            gitService.createBranch(first, "jhipster-online/feature");
            commitFile(first, "first.txt");
            gitService.pushBranch(first, user, GitProvider.GITHUB, "jhipster-online/feature");
        }
        ObjectId before = head(bare, "refs/heads/jhipster-online/feature");

        try (Git second = gitService.cloneShallow(user, root.resolve("second").toFile(), ORGANIZATION, "shop", GitProvider.GITHUB)) {
            gitService.createBranch(second, "jhipster-online/feature");
            commitFile(second, "second.txt");

            assertThatThrownBy(() -> gitService.pushBranch(second, user, GitProvider.GITHUB, "jhipster-online/feature"))
                .isInstanceOf(TransportException.class)
                .hasMessageContaining("refs/heads/jhipster-online/feature")
                .hasMessageContaining("rejected");
        }
        assertThat(head(bare, "refs/heads/jhipster-online/feature")).isEqualTo(before);
    }

    @Test
    void aSymbolicLinkOfTheRepositoryIsClonedAsAPlainFile() throws Exception {
        File bare = bare("shop");
        Path outside = Files.writeString(root.resolve("outside.txt"), "secret");
        Path source = root.resolve("source");
        try (Git git = Git.cloneRepository().setURI(bare.toURI().toString()).setDirectory(source.toFile()).call()) {
            Files.writeString(source.resolve("README.md"), "readme");
            Files.createSymbolicLink(source.resolve("jhipster-online.jdl"), outside);
            git.add().addFilepattern(".").call();
            git.commit()
                .setSign(false)
                .setMessage("Add a link")
                .setAuthor("jane", "jane@example.com")
                .setCommitter("jane", "jane@example.com")
                .call();
            git.push().setRefSpecs(new org.eclipse.jgit.transport.RefSpec("HEAD:refs/heads/main")).call();
        }

        try (Git clone = gitService.cloneShallow(user, root.resolve("clone").toFile(), ORGANIZATION, "shop", GitProvider.GITHUB)) {
            Path link = clone.getRepository().getWorkTree().toPath().resolve("jhipster-online.jdl");
            assertThat(Files.isSymbolicLink(link)).isFalse();
            assertThat(Files.readString(link)).isEqualTo(outside.toString());
            assertThat(Files.readString(clone.getRepository().getWorkTree().toPath().resolve("README.md"))).isEqualTo("readme");
            assertThat(clone.getRepository().getFullBranch()).isEqualTo("refs/heads/main");
            assertThat(clone.status().call().isClean()).isTrue();

            // Writing the JDL replaces the plain file, never the file the link named
            Files.writeString(link, "entity A");
            assertThat(Files.readString(outside)).isEqualTo("secret");
        }
        try (Git clone = gitService.cloneRepository(user, root.resolve("full").toFile(), ORGANIZATION, "shop", GitProvider.GITHUB)) {
            assertThat(Files.isSymbolicLink(clone.getRepository().getWorkTree().toPath().resolve("jhipster-online.jdl"))).isFalse();
            assertThat(clone.getRepository().getFullBranch()).isEqualTo("refs/heads/main");
        }
    }

    private File bare(String name) throws Exception {
        File bare = root
            .resolve(ORGANIZATION)
            .resolve(name + ".git")
            .toFile();
        Git.init().setBare(true).setDirectory(bare).setInitialBranch("main").call().close();
        return bare;
    }

    private File application(String name) throws Exception {
        Path dir = Files.createDirectories(root.resolve("applications").resolve(name));
        Files.writeString(dir.resolve(".yo-rc.json"), "{\"generator-jhipster\": {\"baseName\": \"" + name + "\"}}");
        return dir.toFile();
    }

    private void commitFile(Git git, String file) throws Exception {
        Files.writeString(git.getRepository().getWorkTree().toPath().resolve(file), file);
        gitService.addAllFilesToRepository(git, git.getRepository().getWorkTree());
        gitService.commit(git, git.getRepository().getWorkTree(), "Add " + file);
    }

    private static ObjectId head(File bare, String ref) throws Exception {
        try (Git git = Git.open(bare)) {
            return git.getRepository().resolve(ref);
        }
    }
}
