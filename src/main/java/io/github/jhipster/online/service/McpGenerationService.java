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
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.service.enums.CiCdTool;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.apache.commons.io.FileUtils;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.zeroturnaround.zip.ZipUtil;

/**
 * The long-running work behind the MCP generation tools: generate an application from JDL or a
 * {@code .yo-rc.json}, push it to a new repository or zip it, and apply JDL or a CI/CD configuration to an
 * existing repository through a pull request. Each step writes to the task log; each method throws on failure,
 * so the caller can mark the task failed.
 */
@Service
public class McpGenerationService {

    private static final Logger log = LoggerFactory.getLogger(McpGenerationService.class);

    /** File name of the JDL of a new application, never derived from user input. */
    public static final String APP_JDL = "app.jdl";

    /** File name of the JDL applied to a repository, committed with the change for review. */
    public static final String REPOSITORY_JDL = "jhipster-online.jdl";

    private final ApplicationProperties applicationProperties;

    private final JHipsterService jHipsterService;

    private final GitService gitService;

    private final GithubService githubService;

    private final GitlabService gitlabService;

    private final LogsService logsService;

    public McpGenerationService(
        ApplicationProperties applicationProperties,
        JHipsterService jHipsterService,
        GitService gitService,
        GithubService githubService,
        GitlabService gitlabService,
        LogsService logsService
    ) {
        this.applicationProperties = applicationProperties;
        this.jHipsterService = jHipsterService;
        this.gitService = gitService;
        this.githubService = githubService;
        this.gitlabService = gitlabService;
        this.logsService = logsService;
    }

    /** A refusal whose message is meant for the user: the task result quotes it. */
    public static class RefusedException extends IllegalArgumentException {

        private static final long serialVersionUID = 1L;

        public RefusedException(String message) {
            super(message);
        }
    }

    /** A repository of a Git provider. */
    public record Repository(GitProvider provider, String organization, String name) {
        public String label() {
            return organization + "/" + name;
        }
    }

    public File workingDir(String taskId) {
        return new File(applicationProperties.getTmpFolder(), "jhipster/applications/" + taskId);
    }

    /**
     * Generates an application in the task's folder, from JDL (with deployments ignored) or from a
     * {@code .yo-rc.json}. Exactly one of the two must be given.
     */
    public File generate(String taskId, String jdl, String yoRc) throws IOException {
        File dir = workingDir(taskId);
        FileUtils.forceMkdir(dir);
        if (jdl != null) {
            Files.writeString(dir.toPath().resolve(APP_JDL), jdl, StandardCharsets.UTF_8);
            jHipsterService.generateFromJdl(taskId, dir, APP_JDL);
        } else {
            Files.writeString(dir.toPath().resolve(".yo-rc.json"), yoRc, StandardCharsets.UTF_8);
            logsService.addLog(taskId, "Running `jhipster` with the given .yo-rc.json");
            jHipsterService.generateApplication(taskId, dir);
        }
        logsService.addLog(taskId, "Application generated");
        return dir;
    }

    /** Zips a generated application next to its folder, deletes the folder, and returns the zip. */
    public File zip(String taskId, File dir) throws IOException {
        File zip = new File(dir.getPath() + ".zip");
        ZipUtil.pack(dir, zip);
        FileUtils.deleteDirectory(dir);
        logsService.addLog(taskId, "Application zipped");
        return zip;
    }

    /** Creates the repository, pushes the generated application to it, and returns the repository URL. */
    public String pushToNewRepository(User user, String taskId, File dir, Repository repository, boolean privateRepository)
        throws IOException, GitAPIException, java.net.URISyntaxException {
        try {
            boolean github = repository.provider() == GitProvider.GITHUB;
            // The repository is created before the push, and JHipster Online cannot delete it (that needs a scope it does
            // not ask for): after a failed push, a retry with the same name reuses the empty repository it left
            java.util.Optional<String> empty = github
                ? githubService.findEmptyRepository(user, repository.organization(), repository.name(), privateRepository)
                : gitlabService.findEmptyRepository(user, repository.organization(), repository.name(), privateRepository);
            String url;
            if (empty.isPresent()) {
                url = empty.get();
                logsService.addLog(taskId, "Using the empty repository " + repository.label());
            } else {
                logsService.addLog(taskId, "Creating the repository " + repository.label());
                url = github
                    ? githubService.createRepository(user, repository.organization(), repository.name(), privateRepository)
                    : gitlabService.createRepository(user, repository.organization(), repository.name(), privateRepository);
            }
            logsService.addLog(taskId, "Pushing the application to " + repository.label());
            try {
                gitService.pushNewApplicationToGit(user, dir, repository.organization(), repository.name(), repository.provider());
            } catch (IOException | GitAPIException | java.net.URISyntaxException | RuntimeException e) {
                logsService.addLog(
                    taskId,
                    "The push failed. Check " +
                        repository.label() +
                        " before retrying: the push may have reached it. If it is still empty, retry with the same name to use it, or delete it."
                );
                throw e;
            }
            logsService.addLog(taskId, "Application pushed to " + url);
            return url;
        } finally {
            FileUtils.deleteQuietly(dir);
        }
    }

    /** Applies JDL to a repository on a new branch and opens a pull (or merge) request; returns its URL. */
    public String applyJdl(User user, String taskId, Repository repository, String jdl) throws Exception {
        File dir = workingDir(taskId);
        try (Git git = cloneProject(user, taskId, dir, repository)) {
            String branch = "jhipster-online-entities-" + taskId.substring(0, 8);
            gitService.createBranch(git, branch);
            java.nio.file.Path target = dir.toPath().resolve(REPOSITORY_JDL);
            // The clone has no symbolic links (core.symlinks is off); this check keeps it that way for the one file
            // JHipster Online writes itself
            if (Files.isSymbolicLink(target)) {
                throw new RefusedException(
                    repository.label() + " has " + REPOSITORY_JDL + " as a symbolic link: JHipster Online does not follow it."
                );
            }
            Files.writeString(
                target,
                jdl,
                StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
                java.nio.file.StandardOpenOption.WRITE,
                java.nio.file.LinkOption.NOFOLLOW_LINKS
            );
            jHipsterService.generateFromJdl(taskId, dir, REPOSITORY_JDL);
            return commitAndOpenPullRequest(
                user,
                taskId,
                git,
                dir,
                repository,
                branch,
                "Update entities from JDL",
                "Entities generated by JHipster Online from the JDL in `" +
                    REPOSITORY_JDL +
                    "`.\n\nReview the regenerated files for custom code that was overwritten, and the Liquibase changelogs before merging."
            );
        } finally {
            FileUtils.deleteQuietly(dir);
        }
    }

    /** Adds a CI/CD configuration to a repository on a new branch and opens a pull (or merge) request; returns its URL. */
    public String addCiCd(User user, String taskId, Repository repository, CiCdTool tool) throws Exception {
        File dir = workingDir(taskId);
        try (Git git = cloneProject(user, taskId, dir, repository)) {
            String branch = tool.branchName(taskId.substring(0, 8));
            gitService.createBranch(git, branch);
            jHipsterService.addCiCd(taskId, dir, tool);
            return commitAndOpenPullRequest(
                user,
                taskId,
                git,
                dir,
                repository,
                branch,
                "Configure " + tool.getCiCdToolName() + " continuous integration",
                "Continuous integration configured by JHipster Online with `jhipster ci-cd " + tool.command() + " --defaults`."
            );
        } finally {
            FileUtils.deleteQuietly(dir);
        }
    }

    private Git cloneProject(User user, String taskId, File dir, Repository repository) throws IOException, GitAPIException {
        FileUtils.forceMkdir(dir);
        logsService.addLog(taskId, "Cloning " + repository.label());
        Git git = gitService.cloneShallow(user, dir, repository.organization(), repository.name(), repository.provider());
        if (!new File(dir, ".yo-rc.json").isFile()) {
            git.close();
            throw new RefusedException(repository.label() + " is not a JHipster application: it has no .yo-rc.json at its root.");
        }
        if (new File(dir, "node_modules").exists()) {
            // The generator must never load code from the repository.
            git.close();
            throw new RefusedException(repository.label() + " commits a node_modules folder, which JHipster Online does not run.");
        }
        return git;
    }

    private String commitAndOpenPullRequest(
        User user,
        String taskId,
        Git git,
        File dir,
        Repository repository,
        String branch,
        String title,
        String body
    ) throws Exception {
        gitService.addAllFilesToRepository(git, dir);
        if (git.status().call().isClean()) {
            throw new RefusedException("The generator changed nothing in " + repository.label() + ": no pull request to open.");
        }
        gitService.commit(git, dir, title);
        logsService.addLog(taskId, "Pushing the branch " + branch);
        gitService.pushBranch(git, user, repository.provider(), branch);
        String url;
        if (repository.provider() == GitProvider.GITHUB) {
            int number = githubService.createPullRequest(user, repository.organization(), repository.name(), title, branch, body);
            url = githubService.getHost() + "/" + repository.label() + "/pull/" + number;
        } else {
            int number = gitlabService.createPullRequest(user, repository.organization(), repository.name(), title, branch, body);
            url = gitlabService.getHost() + "/" + repository.label() + "/-/merge_requests/" + number;
        }
        logsService.addLog(taskId, (repository.provider() == GitProvider.GITHUB ? "Pull" : "Merge") + " request opened: " + url);
        log.info("MCP task {} opened {}", taskId, url);
        return url;
    }
}
