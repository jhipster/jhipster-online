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
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import org.apache.commons.io.FileUtils;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.RemoteAddCommand;
import org.eclipse.jgit.api.ResetCommand;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.api.errors.TransportException;
import org.eclipse.jgit.lib.ConfigConstants;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.PushResult;
import org.eclipse.jgit.transport.RemoteRefUpdate;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class GitService {

    private final Logger log = LoggerFactory.getLogger(GitService.class);

    private final ApplicationProperties applicationProperties;

    private final GenerationTaskService generationTaskService;

    public GitService(ApplicationProperties applicationProperties, GenerationTaskService generationTaskService) {
        this.applicationProperties = applicationProperties;
        this.generationTaskService = generationTaskService;
    }

    public void pushNewApplicationToGit(User user, File workingDir, String organization, String applicationName, GitProvider gitProvider)
        throws GitAPIException, URISyntaxException, IOException {
        log.info("Create Git repository for {}", workingDir);
        Git git = Git.init().setDirectory(workingDir).call();

        addAllFilesToRepository(git, workingDir);
        commit(git, workingDir, "Initial application generation by JHipster");

        log.debug("Adding remote repository {} / {}", organization, applicationName);
        URIish urIish = null;
        if (gitProvider.equals(GitProvider.GITHUB)) {
            urIish = new URIish(applicationProperties.getGithub().getHost() + "/" + organization + "/" + applicationName + ".git");
        } else if (gitProvider.equals(GitProvider.GITLAB)) {
            urIish = new URIish(applicationProperties.getGitlab().getHost() + "/" + organization + "/" + applicationName + ".git").setPass(
                user.getGitlabOAuthToken()
            );
        }
        RemoteAddCommand remoteAddCommand = git.remoteAdd();
        remoteAddCommand.setName("origin");
        remoteAddCommand.setUri(urIish);
        remoteAddCommand.call();

        String currentBranch = git.getRepository().getFullBranch();
        if ("refs/heads/master".equals(currentBranch)) {
            git.branchRename().setNewName("main").call();
        }
        this.push(git, workingDir, user, organization, applicationName, gitProvider);

        log.debug("Repository successfully pushed!");
    }

    public void addAllFilesToRepository(Git git, File workingDir) throws GitAPIException {
        log.debug("Adding all files to repository {}", workingDir);
        git.add().addFilepattern(".").call();
    }

    public void commit(Git git, File workingDir, String message) throws GitAPIException {
        log.debug("Commiting all files to repository {}", workingDir);
        // Never signed: the server has no signing key, and a signing setting in its Git config would fail every commit.
        git.commit().setCommitter("JHipster Bot", "jhipster-bot@jhipster.tech").setSign(false).setMessage(message).call();
    }

    public void push(Git git, File workingDir, User user, String organization, String applicationName, GitProvider gitProvider)
        throws GitAPIException, IOException {
        log.info("Pushing {} to {} / {} for user {}", workingDir, organization, applicationName, user);
        // Without a ref spec, the current branch is pushed
        String branch = git.getRepository().getFullBranch();
        checkPushed(git.push().setCredentialsProvider(getCredentialProvider(user, gitProvider)).call(), branch);
    }

    public Git cloneRepository(User user, File workingDir, String organization, String applicationName, GitProvider gitProvider)
        throws GitAPIException {
        log.debug("Cloning repository {} / {}", organization, applicationName);

        Git git = null;
        if (gitProvider.equals(GitProvider.GITLAB)) {
            git = checkoutWithoutSymlinks(
                Git.cloneRepository()
                    .setURI(applicationProperties.getGitlab().getHost() + "/" + organization + "/" + applicationName + "" + ".git")
                    .setDirectory(workingDir)
                    .setCredentialsProvider(getCredentialProvider(user, gitProvider))
                    .setCloneAllBranches(false)
                    .setNoCheckout(true)
                    .call()
            );
        } else if (gitProvider.equals(GitProvider.GITHUB)) {
            git = checkoutWithoutSymlinks(
                Git.cloneRepository()
                    .setURI(applicationProperties.getGithub().getHost() + "/" + organization + "/" + applicationName + ".git")
                    .setDirectory(workingDir)
                    .setCredentialsProvider(getCredentialProvider(user, gitProvider))
                    .setCloneAllBranches(false)
                    .setNoCheckout(true)
                    .call()
            );
        }

        log.debug("Repository successfully cloned");
        return git;
    }

    /**
     * Clones only the last commit of the default branch, for changes that open a pull request.
     */
    public Git cloneShallow(User user, File workingDir, String organization, String applicationName, GitProvider gitProvider)
        throws GitAPIException {
        String host =
            gitProvider == GitProvider.GITLAB ? applicationProperties.getGitlab().getHost() : applicationProperties.getGithub().getHost();
        return checkoutWithoutSymlinks(
            Git.cloneRepository()
                .setURI(host + "/" + organization + "/" + applicationName + ".git")
                .setDirectory(workingDir)
                .setCredentialsProvider(getCredentialProvider(user, gitProvider))
                .setCloneAllBranches(false)
                .setDepth(1)
                .setNoCheckout(true)
                .call()
        );
    }

    /**
     * Checks out a clone made without a checkout, with {@code core.symlinks} off: a symbolic link of the repository is
     * written as a plain file holding its target, so neither JHipster Online nor the generator can write through one to
     * a file outside the clone.
     */
    static Git checkoutWithoutSymlinks(Git git) throws GitAPIException {
        try {
            StoredConfig config = git.getRepository().getConfig();
            config.setBoolean(ConfigConstants.CONFIG_CORE_SECTION, null, ConfigConstants.CONFIG_KEY_SYMLINKS, false);
            config.save();
            if (git.getRepository().resolve(Constants.HEAD) != null) {
                git.reset().setMode(ResetCommand.ResetType.HARD).setRef(Constants.HEAD).call();
            }
            return git;
        } catch (IOException | GitAPIException | RuntimeException e) {
            git.close();
            if (e instanceof GitAPIException gitApiException) {
                throw gitApiException;
            }
            throw new JGitInternalException("Could not check out the clone without symbolic links", e);
        }
    }

    /** Pushes one branch to origin. */
    public void pushBranch(Git git, User user, GitProvider gitProvider, String branchName) throws GitAPIException {
        checkPushed(
            git.push().setRemote("origin").add(branchName).setCredentialsProvider(getCredentialProvider(user, gitProvider)).call(),
            Constants.R_HEADS + branchName
        );
    }

    /**
     * JGit reports a ref the remote refused (not a fast-forward, a protected branch, a hook) in the push result instead
     * of throwing: fails unless {@code ref} was updated or already up to date.
     */
    static void checkPushed(Iterable<PushResult> results, String ref) throws TransportException {
        RemoteRefUpdate update = null;
        for (PushResult result : results) {
            RemoteRefUpdate candidate = result.getRemoteUpdate(ref);
            if (candidate != null) {
                update = candidate;
            }
        }
        if (update == null) {
            throw new TransportException("The push did not update " + ref);
        }
        RemoteRefUpdate.Status status = update.getStatus();
        if (status != RemoteRefUpdate.Status.OK && status != RemoteRefUpdate.Status.UP_TO_DATE) {
            throw new TransportException(
                "The push of " + ref + " was rejected: " + status + (update.getMessage() == null ? "" : " (" + update.getMessage() + ")")
            );
        }
    }

    public void createBranch(Git git, String branchName) throws GitAPIException {
        git.checkout().setName(branchName).setCreateBranch(true).call();

        log.debug("Branch successfully created");
    }

    /**
     * If a generation failed, it could have left a non-empty directory.
     */
    @Scheduled(fixedDelay = 60_000L)
    public void cleanUpOldApplications() {
        File workingDir = new File(applicationProperties.getTmpFolder() + "/jhipster/applications/");
        if (workingDir.exists()) {
            File[] files = workingDir.listFiles();
            long now = System.currentTimeMillis();
            long tenMinutesAgo = now - 10 * 60_000;
            // A zip is the download of an MCP task: it lives as long as its link.
            long zipsBefore = now - Math.max(10 * 60_000, applicationProperties.getMcp().getDownloadTimeToLive().toMillis()) - 60_000;
            for (File file : files == null ? new File[0] : files) {
                String name = file.getName();
                boolean zip = name.endsWith(".zip");
                String taskId = zip ? name.substring(0, name.length() - ".zip".length()) : name;
                if (!zip && isActive(taskId)) {
                    // A task waiting for the generator, or running a long clone, does not touch its folder.
                    continue;
                }
                if (file.lastModified() < (zip ? zipsBefore : tenMinutesAgo)) {
                    log.info("Removing directory '{}'", file.getAbsolutePath());
                    FileUtils.deleteQuietly(file);
                }
            }
        }
    }

    private boolean isActive(String taskId) {
        try {
            return generationTaskService.isActive(taskId);
        } catch (RuntimeException e) {
            log.warn("Could not read task {}: {}", taskId, e.getMessage());
            return true;
        }
    }

    public void cleanUpDirectory(File workingDir) throws IOException {
        log.debug("Cleaning up directory {}", workingDir);
        FileUtils.deleteDirectory(workingDir);
    }

    private CredentialsProvider getCredentialProvider(User user, GitProvider gitProvider) {
        if (gitProvider.equals(GitProvider.GITHUB)) {
            return new UsernamePasswordCredentialsProvider(user.getGithubUser(), user.getGithubOAuthToken());
        } else if (gitProvider.equals(GitProvider.GITLAB)) {
            return new UsernamePasswordCredentialsProvider("oauth2", user.getGitlabOAuthToken());
        }
        return null;
    }
}
