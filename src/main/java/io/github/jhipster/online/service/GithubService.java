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
import io.github.jhipster.online.domain.GitCompany;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.security.SecurityUtils;
import io.github.jhipster.online.service.interfaces.GitProviderService;
import jakarta.annotation.PostConstruct;
import java.io.File;
import java.io.IOException;
import java.net.ConnectException;
import java.util.*;
import java.util.stream.Collectors;
import org.kohsuke.github.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GithubService implements GitProviderService {

    private final Logger log = LoggerFactory.getLogger(GithubService.class);

    private final GeneratorService generatorService;

    private final ApplicationProperties applicationProperties;

    private final LogsService logsService;

    private final GitCompanyRepository gitCompanyRepository;

    private final UserRepository userRepository;

    public GithubService(
        GeneratorService generatorService,
        LogsService logsService,
        ApplicationProperties applicationProperties,
        GitCompanyRepository gitCompanyRepository,
        UserRepository userRepository
    ) {
        this.generatorService = generatorService;
        this.applicationProperties = applicationProperties;
        this.logsService = logsService;
        this.gitCompanyRepository = gitCompanyRepository;
        this.userRepository = userRepository;
    }

    @PostConstruct
    public void init() {
        if (isEnabled()) {
            if (this.applicationProperties.getGithub().getHost().equals("https://github.com")) {
                log.warn("JHipster Online is configured to work on the public GitHub instance at https://github.com");
            } else {
                log.warn(
                    "JHipster Online is configured to work on a private GitHub instance at {}",
                    this.applicationProperties.getGithub().getHost()
                );
            }
        }
    }

    @Override
    public boolean isEnabled() {
        return (
            this.applicationProperties.getGithub().getClientId() != null && this.applicationProperties.getGithub().getClientSecret() != null
        );
    }

    @Override
    public String getHost() {
        return applicationProperties.getGithub().getHost();
    }

    @Override
    public String getClientId() {
        return applicationProperties.getGithub().getClientId();
    }

    /**
     * Sync User data from GitHub.
     */
    @Transactional
    @Override
    public void syncUserFromGitProvider() {
        Optional<User> user = userRepository.findOneByLogin(SecurityUtils.getCurrentUserLogin().orElse(null));
        if (user.isPresent()) {
            this.getSyncedUserFromGitProvider(user.get());
        } else {
            log.info("No user was found to sync with GitHub");
        }
    }

    /**
     * Sync User data from GitHub.
     */
    @Transactional
    @Override
    public User getSyncedUserFromGitProvider(User user) {
        log.info("Syncing user `{}` with GitHub...", user.getLogin());
        try {
            GitHub gitHub = this.getConnection(user);
            GHMyself ghMyself = gitHub.getMyself();
            String githubLogin = ghMyself.getLogin();
            user.setGithubUser(ghMyself.getLogin());
            user.setGithubEmail(ghMyself.getEmail());
            user.setGithubCompany(ghMyself.getCompany());
            user.setGithubLocation(ghMyself.getLocation());
            Set<GitCompany> currentGithubCompanies = user
                .getGitCompanies()
                .stream()
                .filter(c -> c.getGitProvider().equals(GitProvider.GITHUB.getValue()))
                .collect(Collectors.toSet());

            Set<GitCompany> updatedGithubCompanies = new HashSet<>();

            syncUserProjectsFromCompanies(user, gitHub, currentGithubCompanies, updatedGithubCompanies);

            user.setGitCompanies(updatedGithubCompanies);
            List<String> organizationsProjects = updatedGithubCompanies
                .stream()
                .filter(o -> o.getGitProvider().equals("github") && !o.getName().equals(githubLogin))
                .flatMap(o -> o.getGitProjects().stream())
                .collect(Collectors.toList());

            syncUserProjects(user, gitHub, ghMyself, githubLogin, currentGithubCompanies, organizationsProjects);
        } catch (Exception e) {
            log.error("Could not sync user from Git provider. User: `{}`", user.getLogin(), e);
        }
        return user;
    }

    /**
     * Create a GitHub repository and add the JHipster Bot as collaborator.
     */
    @Async
    @Override
    public void createGitProviderRepository(
        User user,
        String applicationId,
        String applicationConfiguration,
        String organization,
        String repositoryName
    ) {
        File workingDir = null;
        try {
            // Generate first: a busy or failed generator must not leave an empty repository behind
            workingDir = this.generatorService.generateGitApplication(applicationId, applicationConfiguration);
            log.info("Beginning to create repository {} / {}", organization, repositoryName);
            GitHub gitHub = this.getConnection(user);
            // After a failed push, a retry with the same name uses the empty repository it left. The website does not ask
            // for a visibility, so the repository keeps the one it has.
            Optional<GHRepository> empty = this.findEmptyRepository(gitHub, organization, repositoryName);
            if (empty.isPresent()) {
                String visibility = empty.get().isPrivate() ? "private" : "public";
                this.logsService.addLog(
                    applicationId,
                    "Using the empty " + visibility + " GitHub repository " + organization + "/" + repositoryName
                );
            } else {
                this.logsService.addLog(applicationId, "Creating GitHub repository");
                GHCreateRepositoryBuilder builder;
                if (user.getGithubUser().equals(organization)) {
                    log.debug("Repository {} belongs to user {}", repositoryName, organization);
                    builder = gitHub.createRepository(repositoryName);
                } else {
                    log.debug("Repository {} belongs to organization {}", repositoryName, organization);
                    builder = gitHub.getOrganization(organization).createRepository(repositoryName);
                }
                log.info("Creating repository {} / {}", organization, repositoryName);
                builder.create();
                this.logsService.addLog(applicationId, "GitHub repository created!");
            }

            this.generatorService.pushGeneratedApplication(
                user,
                applicationId,
                workingDir,
                organization,
                repositoryName,
                GitProvider.GITHUB
            );

            this.logsService.addLog(applicationId, "Generation finished");
        } catch (Exception e) {
            this.logsService.addLog(applicationId, "Error during generation: " + e.getMessage());
            this.logsService.addLog(applicationId, "Generation failed");
        } finally {
            if (workingDir != null) {
                // Already gone after a successful push; left behind when the repository could not be created or pushed
                this.generatorService.deleteGeneratedApplication(workingDir);
            }
        }
    }

    /**
     * Creates an empty repository for the user or one of their organizations, and returns its web URL.
     */
    public String createRepository(User user, String organization, String repositoryName, boolean privateRepository) throws IOException {
        GitHub gitHub = this.getConnection(user);
        GHCreateRepositoryBuilder builder = organization.equals(user.getGithubUser())
            ? gitHub.createRepository(repositoryName)
            : gitHub.getOrganization(organization).createRepository(repositoryName);
        return builder.private_(privateRepository).create().getHtmlUrl().toString();
    }

    /**
     * The web URL of {@code organization/repositoryName} when it exists, has no branch yet (nothing was ever pushed) and
     * has the requested visibility: a repository an earlier push failed to fill, which a retry can reuse.
     */
    public java.util.Optional<String> findEmptyRepository(User user, String organization, String repositoryName, boolean privateRepository)
        throws IOException {
        return this.findEmptyRepository(this.getConnection(user), organization, repositoryName)
            .filter(repository -> repository.isPrivate() == privateRepository)
            .map(repository -> repository.getHtmlUrl().toString());
    }

    /** {@code organization/repositoryName}, whatever its visibility, when it exists and has no branch yet. */
    private Optional<GHRepository> findEmptyRepository(GitHub gitHub, String organization, String repositoryName) throws IOException {
        String fullName = organization + "/" + repositoryName;
        GHRepository repository;
        try {
            repository = gitHub.getRepository(fullName);
        } catch (java.io.FileNotFoundException e) {
            return Optional.empty();
        }
        // GitHub redirects the old name of a renamed repository to the new one: that is not the repository asked for
        if (!fullName.equalsIgnoreCase(repository.getFullName()) || !repository.getBranches().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(repository);
    }

    public int createPullRequest(User user, String organization, String repositoryName, String title, String branchName, String body)
        throws IOException {
        log.info("Creating Pull Request on repository {} / {}", organization, repositoryName);

        GitHub gitHub = this.getConnection(user);
        GHRepository repository = gitHub.getRepository(organization + "/" + repositoryName);
        int number = repository.createPullRequest(title, branchName, repository.getDefaultBranch(), body).getNumber();

        log.info("Pull Request created!");
        return number;
    }

    @Override
    public boolean isConfigured() {
        Optional<User> user = userRepository.findOneByLogin(SecurityUtils.getCurrentUserLogin().orElse(null));

        return user.isPresent() && user.get().getGithubOAuthToken() != null;
    }

    /**
     * Connect to GitHub as the current logged in user.
     */
    private GitHub getConnection(User user) throws IOException {
        log.debug("Authenticating as User `{}`", user.getGithubUser());
        if (user.getGithubOAuthToken() == null) {
            throw new ConnectException("No GitHub token configured.");
        }
        return GitHub.connectUsingOAuth(user.getGithubOAuthToken());
    }

    /**
     * Delete all the github organizations.
     *
     */
    @Transactional
    public void deleteAllOrganizationsUser(User user) {
        log.debug("Request to delete all github organizations for user {}", user.getLogin());
        gitCompanyRepository.deleteAllByUserLoginAndGitProvider(user.getLogin(), GitProvider.GITHUB.getValue());
    }

    /**
     *  Sync the projects from the user's companies
     */
    private void syncUserProjectsFromCompanies(
        User user,
        GitHub gitHub,
        Set<GitCompany> currentGithubCompanies,
        Set<GitCompany> updatedGithubCompanies
    ) throws IOException {
        Map<String, GHOrganization> githubOrganizations = gitHub.getMyOrganizations();
        for (Map.Entry<String, GHOrganization> entry : githubOrganizations.entrySet()) {
            String githubOrganizationName = entry.getKey();
            log.debug("Syncing company `{}`", githubOrganizationName);
            GitCompany company;
            // Create company if it does not already exist
            Optional<GitCompany> currentGitHubOrganization = currentGithubCompanies
                .stream()
                .filter(g -> g.getName().equals(githubOrganizationName))
                .findFirst();

            if (currentGitHubOrganization.isEmpty()) {
                log.debug("Saving new company `{}`", githubOrganizationName);
                company = new GitCompany();
                company.setName(githubOrganizationName);
                company.setUser(user);
                company.setGitProvider(GitProvider.GITHUB.getValue());
                company = gitCompanyRepository.save(company);
            } else {
                company = currentGitHubOrganization.get();
            }
            log.debug("Adding company `{}` to user", company.getName());
            updatedGithubCompanies.add(company);
            company.setGitProjects(new ArrayList<>(githubOrganizations.get(githubOrganizationName).getRepositories().keySet()));
        }
    }

    /**
     * Sync the user's projects
     */
    private void syncUserProjects(
        User user,
        GitHub gitHub,
        GHMyself ghMyself,
        String githubLogin,
        Set<GitCompany> currentGithubCompanies,
        List<String> organizationsProjects
    ) throws Exception {
        log.debug("Syncing user's projects");
        GitCompany myOrganization = isKnownCompany(ghMyself, currentGithubCompanies)
            ? findKnownGitCompany(ghMyself, currentGithubCompanies)
            : addNewGitCompany(user, githubLogin);
        try {
            List<String> ownedProjects = gitHub
                .getMyself()
                .getAllRepositories()
                .keySet()
                .stream()
                .filter(ghRepository -> organizationsProjects.stream().noneMatch(p -> p.equals(ghRepository)))
                .collect(Collectors.toList());
            myOrganization.setGitProjects(ownedProjects);
        } catch (IOException e) {
            log.error("Could not sync GitHub repositories for user `{}`: {}", user.getLogin(), e.getMessage());
        }
    }

    private boolean isKnownCompany(GHMyself ghMyself, Set<GitCompany> currentGithubCompanies) {
        return currentGithubCompanies.stream().anyMatch(company -> company.getName().equals(ghMyself.getLogin()));
    }

    private GitCompany addNewGitCompany(User user, String githubLogin) {
        var myOrganization = new GitCompany();
        myOrganization.setName(githubLogin);
        myOrganization.setUser(user);
        myOrganization.setGitProvider(GitProvider.GITHUB.getValue());
        gitCompanyRepository.save(myOrganization);
        return myOrganization;
    }

    private GitCompany findKnownGitCompany(GHMyself ghMyself, Set<GitCompany> currentGithubCompanies) throws Exception {
        return currentGithubCompanies
            .stream()
            .filter(company -> company.getName().equals(ghMyself.getLogin()))
            .findFirst()
            .orElseThrow(Exception::new);
    }
}
